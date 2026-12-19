#include "synth.h"

#include <algorithm>
#include <cmath>
#include <complex>
#include <memory>
#include <stdexcept>

namespace {
using cd = std::complex<double>;
const double PI = 3.14159265358979323846;

// Radix-2 FFT plan for one size: bit-reversal permutation and the n/2 twiddles exp(-2 pi i k / n), each computed
// directly (no recurrence). Plans are cached per thread.
struct FftPlan {
    size_t n = 0;
    std::vector<uint32_t> rev;
    std::vector<cd> tw;
};
const FftPlan& fft_plan(size_t n) {
    thread_local std::vector<std::unique_ptr<FftPlan>> cache;
    for (const auto& p : cache) if (p->n == n) return *p;
    auto p = std::make_unique<FftPlan>();
    p->n = n;
    p->rev.resize(n);
    for (size_t i = 1, j = 0; i < n; ++i) {
        size_t bit = n >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        p->rev[i] = uint32_t(j);
    }
    p->tw.resize(n / 2);
    for (size_t k = 0; k < n / 2; ++k) p->tw[k] = std::polar(1.0, -2 * PI * double(k) / double(n));
    cache.push_back(std::move(p));
    return *cache.back();
}

// In-place iterative radix-2 FFT (n a power of two). inverse: no 1/n scaling.
void fft(cd* a, size_t n, bool inverse) {
    const FftPlan& p = fft_plan(n);
    for (size_t i = 1; i < n; ++i) if (i < p.rev[i]) std::swap(a[i], a[p.rev[i]]);
    for (size_t len = 2; len <= n; len <<= 1) {
        const size_t half = len / 2, step = n / len;
        for (size_t i = 0; i < n; i += len) {
            for (size_t k = 0; k < half; ++k) {
                const cd w = inverse ? std::conj(p.tw[k * step]) : p.tw[k * step];
                const cd u = a[i + k], v = a[i + k + half] * w;
                a[i + k] = u + v;
                a[i + k + half] = u - v;
            }
        }
    }
}
void fft(std::vector<cd>& a, bool inverse) { fft(a.data(), a.size(), inverse); }

// Two real frames in one complex FFT: z = a + i b -> A[k] = (Z[k] + conj Z[n-k]) / 2, B[k] = (Z[k] - conj Z[n-k]) / 2i
void split_pair(const cd* z, size_t n, cd* A, cd* B) {
    for (size_t k = 0; k <= n / 2; ++k) {
        const cd zk = z[k], zc = std::conj(z[(n - k) % n]);
        A[k] = 0.5 * (zk + zc);
        if (B) B[k] = cd(0.0, -0.5) * (zk - zc);
    }
}
// Inverse of two one-sided spectra at once: z = full(A) + i full(B); after the inverse FFT, Re z = a, Im z = b.
// A and B get the irfft convention first (the imaginary parts of DC and Nyquist are ignored).
void join_pair(cd* A, cd* B, size_t n, cd* z) {
    const size_t h = n / 2;
    A[0] = cd(A[0].real(), 0.0); A[h] = cd(A[h].real(), 0.0);
    if (B) { B[0] = cd(B[0].real(), 0.0); B[h] = cd(B[h].real(), 0.0); }
    for (size_t k = 0; k <= h; ++k) z[k] = A[k] + (B ? cd(0.0, 1.0) * B[k] : cd(0.0));
    for (size_t k = 1; k < h; ++k) z[n - k] = std::conj(A[k]) + (B ? cd(0.0, 1.0) * std::conj(B[k]) : cd(0.0));
}

int clamp_threads(int t) { return std::max(1, t); }

std::vector<double> hann(int n) {                       // torch.hann_window(n) (periodic)
    std::vector<double> w(n);
    for (int i = 0; i < n; ++i) w[i] = 0.5 - 0.5 * std::cos(2 * PI * i / n);
    return w;
}

// cepstrum_response: exp(rfft(buffer)) with the real part clamped to [-14, 6]; buffer = causal at the start, the
// anticausal coefficients (flipped) at the end. Returns fft/2+1 bins.
void cepstrum_response(const float* causal, int n_causal, const float* anti, int n_anti, int n_fft, std::vector<cd>& work,
                       cd* out) {
    work.assign(n_fft, cd(0));
    for (int i = 0; i < n_causal; ++i) work[i] = causal[i];
    for (int j = 0; j < n_anti; ++j) work[n_fft - n_anti + j] = anti[n_anti - 1 - j];
    fft(work, false);
    for (int k = 0; k <= n_fft / 2; ++k) {
        const double re = std::clamp(work[k].real(), -14.0, 6.0);
        out[k] = std::polar(std::exp(re), work[k].imag());
    }
}

// SourceFilter._shape: STFT (centered, zero padded, Hann), multiply by response[frame][bin], inverse STFT (overlap-add,
// divided by the summed squared window), trimmed to the source length. The source is padded with fft/2 trailing zeros
// first, as in the model.
template <typename ResponseFn>   // response(frame, cd* bins): fills fft/2+1 bins for one frame, on demand
std::vector<double> shape(const std::vector<double>& source_in, ResponseFn&& response, int frames, int n_fft, int hop) {
    const int S = int(source_in.size());
    const int L = S + n_fft / 2;                                    // F.pad(source, (0, fft // 2))
    const int bins = n_fft / 2 + 1;
    const int n_frames = 1 + L / hop;
    if (n_frames != frames) throw std::runtime_error("filter frames do not match the source");
    std::vector<double> padded(L + n_fft, 0.0);                    // center=True: n_fft/2 zeros on both sides
    std::copy(source_in.begin(), source_in.end(), padded.begin() + n_fft / 2);
    const std::vector<double> w = hann(n_fft);
    std::vector<double> ola(size_t(n_fft) + size_t(hop) * (n_frames - 1), 0.0), env(ola.size(), 0.0);
    std::vector<cd> buf(n_fft), r(bins);
    for (int f = 0; f < n_frames; ++f) {
        const double* x = padded.data() + size_t(f) * hop;
        for (int n = 0; n < n_fft; ++n) buf[n] = cd(x[n] * w[n], 0.0);
        fft(buf, false);
        response(f, r.data());
        for (int k = 0; k < bins; ++k) buf[k] *= r[k];
        // one-sided -> full Hermitian spectrum (irfft ignores the imaginary part of DC and Nyquist)
        buf[0] = cd(buf[0].real(), 0.0);
        buf[n_fft / 2] = cd(buf[n_fft / 2].real(), 0.0);
        for (int k = 1; k < n_fft / 2; ++k) buf[n_fft - k] = std::conj(buf[k]);
        fft(buf, true);
        double* o = ola.data() + size_t(f) * hop;
        double* e = env.data() + size_t(f) * hop;
        for (int n = 0; n < n_fft; ++n) {
            o[n] += buf[n].real() / n_fft * w[n];
            e[n] += w[n] * w[n];
        }
    }
    std::vector<double> y(S);
    for (int i = 0; i < S; ++i) {                                   // drop the centering pad, keep the first S samples
        const size_t j = size_t(i) + n_fft / 2;
        y[i] = env[j] > 1e-11 ? ola[j] / env[j] : 0.0;
    }
    return y;
}
}  // namespace

std::vector<float> vocos_istft(const float* head, int frames, int n_fft, int hop) {
    const int bins = n_fft / 2 + 1;
    const std::vector<double> w = hann(n_fft);
    std::vector<double> ola(size_t(n_fft) + size_t(hop) * (frames - 1), 0.0), env(ola.size(), 0.0);
    std::vector<cd> buf(n_fft);
    for (int f = 0; f < frames; ++f) {
        const float* row = head + size_t(f) * 2 * bins;                // [log magnitude x bins, phase x bins]
        for (int k = 0; k < bins; ++k) buf[k] = std::polar(std::min(std::exp(double(row[k])), 100.0), double(row[bins + k]));
        buf[0] = cd(buf[0].real(), 0.0);                               // irfft ignores the imaginary part of DC and Nyquist
        buf[n_fft / 2] = cd(buf[n_fft / 2].real(), 0.0);
        for (int k = 1; k < n_fft / 2; ++k) buf[n_fft - k] = std::conj(buf[k]);
        fft(buf, true);
        double* o = ola.data() + size_t(f) * hop;
        double* e = env.data() + size_t(f) * hop;
        for (int n = 0; n < n_fft; ++n) {
            o[n] += buf[n].real() / n_fft * w[n];
            e[n] += w[n] * w[n];
        }
    }
    const size_t S = size_t(hop) * (frames - 1);                       // center=True: n_fft/2 trimmed at both ends
    std::vector<float> y(S);
    for (size_t i = 0; i < S; ++i) {
        const size_t j = i + n_fft / 2;
        y[i] = float(env[j] > 1e-11 ? ola[j] / env[j] : 0.0);
    }
    return y;
}

std::vector<float> pulse_train(const float* f0, int T, int sample_rate, int hop, double limit, int threads) {
    std::vector<double> knots(T + 1);
    for (int t = 0; t < T; ++t) knots[t] = std::log(std::max<double>(f0[t], 1.0));
    knots[T] = knots[T - 1];
    const int S = T * hop;
    std::vector<float> out(S);
    // frequency per sample (parallel), running phase (serial: the same sums in the same order), waveform (parallel)
    std::vector<double> freq(S), cum(S);
#pragma omp parallel for num_threads(clamp_threads(threads)) schedule(static)
    for (int i = 0; i < S; ++i) {
        const double position = double(i) / hop;
        const size_t low = size_t(std::floor(position));
        const double weight = position - double(low);
        freq[i] = std::exp(knots[low] * (1 - weight) + knots[low + 1] * weight);
    }
    double running = 0.0;
    for (int i = 0; i < S; ++i) { running += freq[i] / sample_rate; cum[i] = running; }
#pragma omp parallel for num_threads(clamp_threads(threads)) schedule(static)
    for (int i = 0; i < S; ++i) {
        const double frequency = freq[i];
        double theta = std::fmod(2 * PI * cum[i], 2 * PI);
        if (theta < 0) theta += 2 * PI;
        const double harmonics = std::max(limit * sample_rate / frequency, 1.0);
        const double whole = std::floor(harmonics);
        const double den = 2 * std::sin(theta / 2);
        const double core = std::fabs(den) < 1e-7 ? whole : std::sin((whole + 0.5) * theta) / den - 0.5;
        const double wave = core + (harmonics - whole) * std::cos((whole + 1) * theta);
        out[i] = float(wave * std::sqrt(2.0 / harmonics));
    }
    return out;
}

namespace {
// torch.stft(x, n_fft, hop, window=hann, center=True, pad_mode="reflect", return_complex=True): [frames][bins] as (re, im)
std::vector<double> stft_reflect(const std::vector<double>& x, int n_fft, int hop, int& frames, int threads) {
    const int S = int(x.size()), half = n_fft / 2, bins = n_fft / 2 + 1;
    if (S <= half) throw std::runtime_error("signal too short for the STFT");
    std::vector<double> padded(size_t(S) + n_fft);
    for (int j = 0; j < half; ++j) padded[j] = x[half - j];                      // reflect, edge sample not repeated
    std::copy(x.begin(), x.end(), padded.begin() + half);
    for (int j = 0; j < half; ++j) padded[size_t(half) + S + j] = x[S - 2 - j];
    frames = 1 + S / hop;
    const std::vector<double> w = hann(n_fft);
    std::vector<double> out(size_t(frames) * bins * 2);
    const int pairs = (frames + 1) / 2;
    fft_plan(n_fft);
#pragma omp parallel num_threads(clamp_threads(threads))
    {
        std::vector<cd> z(n_fft), A(bins), B(bins);
#pragma omp for schedule(static)
        for (int pi = 0; pi < pairs; ++pi) {
            const int fa = 2 * pi, fb = fa + 1;
            const double* pa = padded.data() + size_t(fa) * hop;
            const double* pb = fb < frames ? padded.data() + size_t(fb) * hop : nullptr;
            for (int n = 0; n < n_fft; ++n) z[n] = cd(pa[n] * w[n], pb ? pb[n] * w[n] : 0.0);
            fft(z.data(), size_t(n_fft), false);
            split_pair(z.data(), size_t(n_fft), A.data(), pb ? B.data() : nullptr);
            double* oa = out.data() + size_t(fa) * bins * 2;
            for (int k = 0; k < bins; ++k) { oa[2 * k] = A[k].real(); oa[2 * k + 1] = A[k].imag(); }
            if (pb) {
                double* ob = out.data() + size_t(fb) * bins * 2;
                for (int k = 0; k < bins; ++k) { ob[2 * k] = B[k].real(); ob[2 * k + 1] = B[k].imag(); }
            }
        }
    }
    return out;
}

// torch.istft(spec, n_fft, hop, window=hann, center=True, length=S) for spec [frames][bins] given per bin by `bin(f, k)`.
template <typename BinFn>
std::vector<double> istft(BinFn&& bin, int frames, int n_fft, int hop, size_t S, int threads) {
    const std::vector<double> w = hann(n_fft);
    const int bins = n_fft / 2 + 1, pairs = (frames + 1) / 2;
    // every frame's windowed inverse (two frames per complex FFT, in parallel), then the overlap-add in frame order
    std::vector<double> framed(size_t(frames) * n_fft);
    fft_plan(n_fft);
#pragma omp parallel num_threads(clamp_threads(threads))
    {
        std::vector<cd> z(n_fft), A(bins), B(bins);
#pragma omp for schedule(static)
        for (int pi = 0; pi < pairs; ++pi) {
            const int fa = 2 * pi, fb = fa + 1;
            const bool has_b = fb < frames;
            for (int k = 0; k < bins; ++k) { A[k] = bin(fa, k); if (has_b) B[k] = bin(fb, k); }
            join_pair(A.data(), has_b ? B.data() : nullptr, size_t(n_fft), z.data());
            fft(z.data(), size_t(n_fft), true);
            double* oa = framed.data() + size_t(fa) * n_fft;
            for (int n = 0; n < n_fft; ++n) oa[n] = z[n].real() / n_fft * w[n];
            if (has_b) {
                double* ob = framed.data() + size_t(fb) * n_fft;
                for (int n = 0; n < n_fft; ++n) ob[n] = z[n].imag() / n_fft * w[n];
            }
        }
    }
    std::vector<double> ola(size_t(n_fft) + size_t(hop) * (frames - 1), 0.0), env(ola.size(), 0.0);
    for (int f = 0; f < frames; ++f) {
        const double* x = framed.data() + size_t(f) * n_fft;
        double* o = ola.data() + size_t(f) * hop;
        double* e = env.data() + size_t(f) * hop;
        for (int n = 0; n < n_fft; ++n) {
            o[n] += x[n];
            e[n] += w[n] * w[n];
        }
    }
    std::vector<double> y(S, 0.0);
    for (size_t i = 0; i < S; ++i) {
        const size_t j = i + n_fft / 2;
        if (j < ola.size()) y[i] = env[j] > 1e-11 ? ola[j] / env[j] : 0.0;
    }
    return y;
}
}  // namespace

std::vector<float> perbin_features(const PerBinConfig& c, const float* acoustic, int C, const float* f0, const float* voiced, int T,
                                   PerBinState& state, std::vector<int32_t>& position) {
    const size_t S = size_t(T) * c.hop;
    const int hb = c.hbins(), hs = c.hsteps();
    // voicing crossfade: avg_pool1d(pad(voiced, (1, 1), replicate), 3, 1), held over each frame's samples
    std::vector<double> v(T);
    for (int t = 0; t < T; ++t)
        v[t] = (double(voiced[std::max(t - 1, 0)]) + voiced[t] + voiced[std::min(t + 1, T - 1)]) / 3.0;
    const std::vector<float> pulses = pulse_train(f0, T, c.sample_rate, c.hop, c.harmonic_limit, c.threads);
    std::vector<double> gated(S);
    for (size_t i = 0; i < S; ++i) gated[i] = double(pulses[i]) * float(v[i / c.hop]);
    int frames = 0;
    state.pulse_spec = stft_reflect(gated, c.hfft, c.hhop, frames, c.threads);
    state.T = T; state.steps = frames;
    if (frames != c.steps(T)) throw std::runtime_error("per-bin step count mismatch");
    const int D = C + 2 + hb;
    std::vector<float> feats(size_t(frames) * D);
    position.resize(frames);
#pragma omp parallel for num_threads(clamp_threads(c.threads)) schedule(static)
    for (int s = 0; s < frames; ++s) {
        const int frame = std::min(s / hs, T - 1);
        float* row = feats.data() + size_t(s) * D;
        std::copy(acoustic + size_t(frame) * C, acoustic + size_t(frame + 1) * C, row);
        row[C] = std::log(std::max(f0[frame], 1.0f) / 200.0f);
        row[C + 1] = float(v[frame]);
        const double* p = state.pulse_spec.data() + size_t(s) * hb * 2;
        for (int k = 0; k < hb; ++k) row[C + 2 + k] = std::log(float(std::hypot(p[2 * k], p[2 * k + 1])) + 1e-4f);
        position[s] = s < hs * T ? s % hs : hs;
    }
    return feats;
}

std::vector<float> perbin_wave(const PerBinConfig& c, const PerBinState& state, const float* out, const float* noise) {
    const int T = state.T, hb = c.hbins(), nb = c.nbins(), ns = c.nsub(), O = c.outputs();
    const size_t S = size_t(T) * c.hop;
    // harmonic: P * exp(min(log gain, 6)) * e^(i rotation), inverse STFT
    auto hbin = [&](int s, int k) {
        const double* p = state.pulse_spec.data() + (size_t(s) * hb + k) * 2;
        const float* o = out + size_t(s) * O;
        const float gain = std::exp(std::min(o[k], 6.0f));
        return cd(p[0], p[1]) * std::polar(double(gain), double(o[hb + k]));
    };
    const std::vector<double> yh = istft(hbin, state.steps, c.hfft, c.hhop, S, c.threads);
    // noise: STFT (5.3 ms window), gain per bin and sub-step (row r = step r / nsub, sub-step r % nsub), inverse STFT
    int nframes = 0;
    const std::vector<double> N = stft_reflect(std::vector<double>(noise, noise + S), c.nfft, c.nhop, nframes, c.threads);
    if (nframes > state.steps * ns) throw std::runtime_error("per-bin noise frames exceed the network's sub-steps");
    auto nbin = [&](int r, int k) {
        const double* x = N.data() + (size_t(r) * nb + k) * 2;
        const float g = std::exp(std::min(out[size_t(r / ns) * O + 2 * hb + (r % ns) * nb + k], 6.0f));
        return cd(x[0] * g, x[1] * g);
    };
    const std::vector<double> yn = istft(nbin, nframes, c.nfft, c.nhop, S, c.threads);
    std::vector<float> wave(S);
    for (size_t i = 0; i < S; ++i) wave[i] = float(yh[i] + yn[i]);
    return wave;
}

std::vector<float> synthesize_wave(const SynthConfig& c, const float* harmonic, const float* noise_head, const float* f0,
                                   int T, const float* noise) {
    const int hsteps = c.hop / c.synth_hop, nsteps = c.hop / c.noise_hop;
    const int hw = c.cep_causal + c.cep_anti + hsteps, nw = c.noise_cep + nsteps;
    const int last = T - 1;
    const size_t S = size_t(T) * c.hop;
    std::vector<cd> work;
    // harmonic branch: envelope interpolated between frames, one gain per sub-frame
    const int hframes = hsteps * T + 3;
    std::vector<float> causal(c.cep_causal), anti(c.cep_anti);
    auto hresp = [&](int j, cd* out) {
        const int sub = std::min(j, hsteps * T - 1);
        const int here = sub / hsteps, following = std::min((sub + 1) / hsteps, last);
        const float* a = harmonic + size_t(here) * hw;
        const float* b = harmonic + size_t(following) * hw;
        for (int k = 0; k < c.cep_causal; ++k) causal[k] = 0.5f * (a[k] + b[k]) * c.causal_lifter[k];
        for (int k = 0; k < c.cep_anti; ++k)
            anti[k] = 0.5f * (a[c.cep_causal + k] + b[c.cep_causal + k]) * c.anti_lifter[k];
        const int gi = sub;                                         // gains flattened [T * hsteps]
        causal[0] += harmonic[size_t(gi / hsteps) * hw + c.cep_causal + c.cep_anti + gi % hsteps];
        cepstrum_response(causal.data(), c.cep_causal, anti.data(), c.cep_anti, c.synth_fft, work, out);
    };
    // noise branch: one envelope per frame, nsteps gains per frame
    const int nframes = nsteps * T + 3;
    std::vector<float> shp(c.noise_cep);
    auto nresp = [&](int j, cd* out) {
        const int sub = std::min(j, nsteps * T - 1);
        const float* a = noise_head + size_t(sub / nsteps) * nw;
        for (int k = 0; k < c.noise_cep; ++k) shp[k] = a[k] * c.noise_lifter[k];
        shp[0] += noise_head[size_t(sub / nsteps) * nw + c.noise_cep + sub % nsteps];
        cepstrum_response(shp.data(), c.noise_cep, nullptr, 0, c.noise_fft, work, out);
    };
    const std::vector<float> pulses = pulse_train(f0, T, c.sample_rate, c.hop, c.harmonic_limit, 1);
    std::vector<double> ps(pulses.begin(), pulses.end()), ns(noise, noise + S);
    const std::vector<double> yh = shape(ps, hresp, hframes, c.synth_fft, c.synth_hop);
    const std::vector<double> yn = shape(ns, nresp, nframes, c.noise_fft, c.noise_hop);
    std::vector<float> wave(S);
    for (size_t i = 0; i < S; ++i) wave[i] = float(yh[i] + yn[i]);
    return wave;
}
