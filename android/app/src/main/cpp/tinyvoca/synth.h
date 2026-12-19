// Source-filter synthesizer of the Hindi tiny-voca TTS: a C++ port of tiny_voca.model.SourceFilter.forward and
// pulse_train (tinyvoca/tts_hi/tiny_voca/model.py). Plain C++, no ggml: the network only predicts the per-frame heads.
#pragma once
#include <cstdint>
#include <vector>

struct SynthConfig {
    int sample_rate = 24000, hop = 256;
    int synth_fft = 512, synth_hop = 128, noise_fft = 256, noise_hop = 64;
    int cep_causal = 80, cep_anti = 16, noise_cep = 32;
    float harmonic_limit = 0.47f;
    std::vector<float> causal_lifter, anti_lifter, noise_lifter;
};

// harmonic: [T][cep_causal + cep_anti + hop/synth_hop] row-major, noise_head: [T][noise_cep + hop/noise_hop],
// f0: [T] Hz, noise: T*hop white-noise samples. Returns T*hop samples.
std::vector<float> synthesize_wave(const SynthConfig& c, const float* harmonic, const float* noise_head, const float* f0,
                                   int T, const float* noise);

// Vocos ISTFTHead after its Linear: head [frames][n_fft + 2] = (log magnitude, phase) per bin -> torch.istft
// (center=True, periodic Hann, window = n_fft). Returns hop * (frames - 1) samples.
std::vector<float> vocos_istft(const float* head, int frames, int n_fft, int hop);

// Band-limited pulse train (unit power), as model.pulse_train.
std::vector<float> pulse_train(const float* f0, int T, int sample_rate, int hop, double limit, int threads = 1);

// Per-bin synthesizer (tiny_voca/perbin.py, PerBinSynth.forward), split around its network, which the engine runs in ggml.
struct PerBinConfig {
    int sample_rate = 24000, hop = 256;
    int hfft = 512, hhop = 128, nfft = 128, nhop = 32;
    float harmonic_limit = 0.47f;
    int threads = 1;                   // STFTs, pulse train and features run on this many threads (OpenMP)
    int hbins() const { return hfft / 2 + 1; }
    int nbins() const { return nfft / 2 + 1; }
    int hsteps() const { return hop / hhop; }
    int nsub() const { return hhop / nhop; }
    int steps(int T) const { return hsteps() * T + 1; }           // harmonic STFT frames
    int outputs() const { return 2 * hbins() + nsub() * nbins(); }
};

struct PerBinState {
    int T = 0, steps = 0;
    std::vector<double> pulse_spec;    // [steps][hbins] complex (re, im) of STFT(pulse train * voicing)
};

// Before the network: the gated pulse train's STFT and the network's input features [steps][C + 2 + hbins]
// (acoustic vector of the step's frame, log(F0 / 200), smoothed voicing, log(|P| + 1e-4)), and the sub-step index [steps].
// acoustic: [T][C], f0: [T] Hz, voiced: [T] 0/1.
std::vector<float> perbin_features(const PerBinConfig& c, const float* acoustic, int C, const float* f0, const float* voiced, int T,
                                   PerBinState& state, std::vector<int32_t>& position);

// After the network: out [steps][outputs()] (log gains, phase rotations, noise log gains) -> T*hop samples.
std::vector<float> perbin_wave(const PerBinConfig& c, const PerBinState& state, const float* out, const float* noise);
