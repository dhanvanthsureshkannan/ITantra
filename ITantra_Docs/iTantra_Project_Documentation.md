# iTantra --- Offline Multilingual Walkie-Talkie

**Hackathon:** SHORE Hackathon 2026\
**Problem Statement:** CH-78\
**Platform:** Android\
**Document purpose:** Consolidated project specification, organized part
by part.

> **Scope note:** This document consolidates the project details
> discussed so far. Items explicitly identified as proposals,
> assumptions, or open decisions are not confirmed hackathon
> requirements. Validate them against the official CH-78 brief before
> final submission.

------------------------------------------------------------------------

## 1. Project Overview

### 1.1 Project name

**iTantra**

### 1.2 One-line description

iTantra is an Android application that enables people to communicate
across supported Indian languages without an internet connection by
converting speech into text locally, transmitting compact text messages
over a nearby-device connection, and speaking the received text aloud
using an offline text-to-speech model.

### 1.3 Core idea

Each participating Android phone stores the required speech-to-text
(STT) and text-to-speech (TTS) models locally. A user presses and holds
Push-to-Talk (PTT), speaks in a supported language, and the phone
transcribes the speech on-device. The resulting text is sent to
paired/accepted nearby devices using Bluetooth or Wi-Fi Direct. Each
receiving phone displays the message and uses its own local TTS model to
play it in the original language.

### 1.4 Design principles

-   Fully offline during communication and inference.
-   No cloud APIs, cloud inference, or external AI services at runtime.
-   Local STT and TTS inference on Android devices.
-   Send text rather than raw audio wherever the selected architecture
    permits.
-   Keep the interface simple and focused on communication.
-   Make connection state, speaker ownership, and message delivery
    visible.
-   Measure accuracy, latency, memory use, application size, and
    power/CPU behavior.

------------------------------------------------------------------------

## 2. Problem and Motivation

People who speak different languages may struggle to communicate when
they do not share a common language. In locations with poor or
unavailable internet connectivity, cloud-based translation and speech
services may not be usable.

iTantra aims to provide a local, device-to-device communication path: 1.
Recognize the speaker's speech on their phone. 2. Convert speech into
text locally. 3. Transmit the text over a nearby wireless connection. 4.
Display the text on the receiving phone. 5. Speak the text using the
receiving phone's local TTS model.

The application is intended to reduce dependence on internet
connectivity and reduce transmission bandwidth by sending recognized
text rather than continuous audio.

------------------------------------------------------------------------

## 3. Goals and Non-Goals

### 3.1 Goals

-   Support the Indian languages selected for the project (target
    discussed: at least 10).
-   Perform STT and TTS locally.
-   Operate without internet access after required models and
    application assets are installed.
-   Discover and connect nearby Android devices.
-   Support PTT communication.
-   Show recognized/received text in a readable conversation view.
-   Play received text in its original language using local TTS.
-   Coordinate speaking turns so that only one participant speaks at a
    time in the proposed shared-channel mode.
-   Provide reliable message delivery with acknowledgements and retry
    handling.
-   Benchmark the application on representative Android hardware.

### 3.2 Non-goals / limitations

-   The app cannot communicate beyond the practical range of its
    selected Bluetooth or Wi-Fi Direct connection.
-   Offline operation does not mean unlimited geographical range.
-   The app does not require cloud translation or cloud speech
    recognition.
-   The app should not claim perfect transcription or translation. STT
    recognition quality depends on language, accent, noise, microphone
    quality, and model performance.
-   The current design transcribes speech and plays the recognized text
    in the original language. Cross-language translation is not part of
    the confirmed core flow unless added as a separate feature.

------------------------------------------------------------------------

## 4. Functional Requirements

### 4.1 Device discovery

-   Scan for nearby devices that have made themselves
    discoverable/available through the app's supported connection
    mechanism.
-   Display available device names in a circular or radial discovery
    area.
-   Show scanning, available, pairing, connected, and unavailable
    states.
-   Let the user select a device and initiate a connection or pairing
    request.

### 4.2 Connection and acceptance

-   A selected peer receives a connection or invitation request.
-   The recipient can accept or reject the request.
-   Once accepted and connected, both devices show the connection state.
-   The interface should show the active transport: Bluetooth or Wi-Fi
    Direct.
-   Show per-peer connection quality where the platform exposes a
    meaningful signal metric. If a percentage is displayed, label it as
    an estimate rather than a direct physical measurement.

### 4.3 Push-to-Talk

-   Provide one prominent circular **PUSH TO TALK** control.
-   Press and hold to start speaking/recording.
-   Release to finish capture and begin final transcription/message
    processing, according to the chosen STT pipeline.
-   Display a clear recording/listening state.
-   Prevent a second participant from taking the floor while another
    participant owns it.

### 4.4 Speech-to-text

-   Capture speech using the Android microphone.
-   Run speech recognition locally.
-   Identify or determine the language using the selected
    model/pipeline.
-   Display the recognized text to the sender before or as it is
    transmitted, depending on the final interaction design.
-   Handle low-confidence or empty recognition results gracefully.

### 4.5 Text transmission

-   Send the recognized text to all connected and accepted participants
    in the active communication group, if group mode is implemented.
-   Attach enough metadata to identify the sender, language, message ID,
    sequence, and relevant timing.
-   Use acknowledgements, retries, and duplicate detection to improve
    reliability.
-   Do not send raw audio unless a separately justified fallback is
    designed and approved.

### 4.6 Receiving and text-to-speech

-   Display the received text on every recipient device.
-   Identify the speaker and the original language.
-   Run local TTS on the receiving device.
-   Speak the text in the original language.
-   Provide a visible playback state and handle TTS errors without
    losing the received text.

### 4.7 Emergency alerts

The official problem context discussed includes emergency alerts with
priority and maximum-volume playback. Treat this as a requirement to
validate against the official brief and implement with Android
audio-focus, volume, and user-safety constraints. The app should clearly
identify an emergency message and prioritize its delivery/playback
according to the approved specification.

------------------------------------------------------------------------

## 5. Communication Modes and Scope

### 5.1 Baseline from the problem context

The problem statement was described as communication between two paired
phones, with a PTT walkie-talkie mode and a full-duplex phone mode.

### 5.2 Proposed group extension

A later design proposal expands the experience to multiple accepted
participants: - One participant speaks at a time. - All connected
participants receive the same text. - Each recipient displays and speaks
the message locally. - A shared floor-control mechanism prevents
simultaneous speakers.

This group mode is a proposed extension and should not be represented as
an official requirement unless the hackathon brief permits or requests
it.

### 5.3 Important specification distinction

A strict one-speaker-at-a-time group PTT system is **half-duplex**. The
problem context also mentioned a **full-duplex phone mode**. These are
different communication behaviors. The final architecture and demo
should explicitly implement the modes required by the official CH-78
brief rather than assuming that the proposed half-duplex group behavior
replaces full-duplex operation.

------------------------------------------------------------------------

## 6. End-to-End User Flow

1.  User opens iTantra.
2.  App checks the required permissions and local model availability.
3.  App starts nearby-device discovery.
4.  Nearby available devices appear in the radial discovery area.
5.  User selects a device and sends a connection request.
6.  Recipient accepts the request.
7.  Devices establish a Bluetooth or Wi-Fi Direct connection.
8.  Connected participants appear in the communication interface.
9.  A participant presses and holds PTT.
10. The app obtains the speaking turn/floor lock.
11. The microphone captures speech.
12. Local STT converts speech into text and identifies the language.
13. The app packages the text and metadata into a message.
14. The message is transmitted to connected participants.
15. Recipients acknowledge receipt, display the text, and run local TTS.
16. The speaker's turn is released after the defined completion
    condition.
17. Other participants can then request the speaking turn.

The exact point at which PTT is released, transcription is finalized,
and the floor lock is relinquished must be defined in the
implementation. Do not release the floor so early that two devices can
speak over one another.

------------------------------------------------------------------------

## 7. Proposed System Architecture

### 7.1 High-level components

-   **Android UI layer:** discovery, connection status, PTT, transcript,
    playback and alerts.
-   **Device discovery and connection manager:** Bluetooth and/or Wi-Fi
    Direct discovery, pairing/invitation, connection lifecycle.
-   **Audio capture module:** microphone input and audio buffering.
-   **VAD / speech segmentation:** detects speech and sentence
    boundaries, as required by the problem context.
-   **STT inference engine:** runs the selected offline speech model.
-   **Language identification / routing:** determines which language
    path or model configuration is used.
-   **Message encoder:** creates compact structured text packets.
-   **Transport layer:** sends packets over the selected local wireless
    transport.
-   **Reliability layer:** ACKs, retransmission, sequencing,
    deduplication, integrity checks and buffering.
-   **Floor-control manager:** grants and releases the right to speak in
    half-duplex/group mode.
-   **TTS inference engine:** speaks received text locally in its
    original language.
-   **Session and history manager:** maintains the current session and
    message transcript.

### 7.2 Logical data flow

``` text
SPEAKER PHONE
Microphone
   |
   v
Audio capture -> VAD / segmentation -> Offline STT
                                      |
                                      v
                              Language identification
                                      |
                                      v
                              Text + message metadata
                                      |
                                      v
                         Packet / reliability layer
                                      |
                         Bluetooth or Wi-Fi Direct
                                      |
             +------------------------+------------------------+
             |                        |                        |
             v                        v                        v
       RECEIVER A                RECEIVER B                RECEIVER C
       Packet validation         Packet validation         Packet validation
             |                        |                        |
             v                        v                        v
       Transcript UI             Transcript UI             Transcript UI
             |                        |                        |
             v                        v                        v
       Local offline TTS          Local offline TTS          Local offline TTS
```

### 7.3 Component boundaries

Keep the STT/TTS engines independent from the transport layer. This
allows the model or runtime to be replaced without redesigning device
communication. Similarly, keep the UI independent from low-level
Bluetooth/Wi-Fi Direct operations.

------------------------------------------------------------------------

## 8. Offline AI and Model Strategy

### 8.1 Runtime constraints

-   Model files must be present on the device before offline use.
-   Inference must run locally.
-   No network request should be required to recognize or synthesize
    speech.
-   Model loading, memory use, startup time, and thermal behavior must
    be measured on target devices.

### 8.2 STT candidate discussed

**AI4Bharat IndicConformer multilingual** was identified as a candidate
for research: - Candidate model page:
https://huggingface.co/ai4bharat/indic-conformer-600m-multilingual - The
model was discussed because of its Indian-language coverage. - A
possible Android inference route using ONNX and sherpa-onnx was also
discussed. - Candidate conversion repository:
https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx

These are research candidates, not a final verified model selection.
Confirm language coverage, model license, redistribution rights,
conversion correctness, supported Android runtime, model size, memory
use, latency, and accuracy before integration.

### 8.3 TTS candidate discussed

**Tiny Voca Indic 30M** was identified as a candidate for further
evaluation: - Candidate model page:
https://huggingface.co/RL10x/tiny-voca-indic-30m

This is not a final verified selection. Confirm supported languages,
voice quality, license, model size, Android compatibility, and offline
inference performance.

### 8.4 Model evaluation checklist

For every candidate model, record: - Supported languages and scripts. -
License and commercial/hackathon redistribution permissions. -
Download/package size and on-device storage size. - Peak RAM during
inference. - Cold-start and warm-start latency. - Real-time factor
(RTF). - Word error rate (WER) for STT. - TTS intelligibility and
pronunciation quality. - CPU utilization, battery use, and thermal
behavior. - Android runtime and device compatibility. - Whether
quantization changes accuracy materially.

### 8.5 Model packaging

The intended experience is that each participating phone has the
required models stored locally. Decide whether models are: - bundled in
the APK, - installed as a separate offline model package, or -
downloaded once before use and then available offline.

If a first-time model download is used, clearly state that the
communication session itself remains offline after installation. A truly
air-gapped setup requires transferring model packages without internet.

------------------------------------------------------------------------

## 9. Language Support

The target discussed is **at least 10 Indian languages**. The final list
must be selected based on verified overlap between the STT and TTS
models.

Do not assume that a model's advertised language count means every
language has equally strong STT and TTS support. Maintain a language
support matrix:

  --------------------------------------------------------------------------
  Language       STT supported  TTS supported  Tested on      Quality result
                                               device         
  -------------- -------------- -------------- -------------- --------------
  Language 1     To verify      To verify      Pending        Pending

  Language 2     To verify      To verify      Pending        Pending

  Language 3     To verify      To verify      Pending        Pending

  Additional     To verify      To verify      Pending        Pending
  languages                                                   
  --------------------------------------------------------------------------

The application should preserve the original language metadata with each
message so recipients select the correct TTS voice/model.

------------------------------------------------------------------------

## 10. Connectivity and Transport

### 10.1 Bluetooth

Potential advantages: - Commonly available on Android phones. - Suitable
for nearby peer-to-peer communication. - Can support low-volume text
messaging.

Constraints: - Practical range and throughput vary by Bluetooth version,
device, environment, and implementation. - Discovery, pairing,
permissions, and background behavior require careful Android
integration.

### 10.2 Wi-Fi Direct

Potential advantages: - Can provide a local device-to-device network
without an internet connection. - Typically offers higher throughput
than Bluetooth.

Constraints: - Android support and behavior vary by device and OS
version. - Connection setup, group ownership, permissions, and lifecycle
handling add complexity.

### 10.3 Transport strategy

The app may expose Bluetooth and Wi-Fi Direct as connection options, but
the final implementation should choose a primary transport and define
fallback behavior. Do not imply that both transports are automatically
active or seamlessly interchangeable unless that behavior is implemented
and tested.

### 10.4 Range

Communication range is limited by the chosen wireless technology, phone
hardware, antenna characteristics, obstacles, interference, and
environment. State measured test results rather than promising a fixed
universal range.

------------------------------------------------------------------------

## 11. Message Protocol and Reliability

A proposed message envelope may contain:

  -----------------------------------------------------------------------
  Field                               Purpose
  ----------------------------------- -----------------------------------
  `session_id`                        Identifies the communication
                                      session

  `message_id`                        Unique message identifier for
                                      deduplication

  `sequence_number`                   Preserves message order

  `sender_id`                         Identifies the originating
                                      participant

  `language_code`                     Original language for display and
                                      TTS selection

  `message_type`                      Normal text, control,
                                      acknowledgement, emergency, etc.

  `payload`                           Recognized text

  `timestamp`                         Message creation time

  `integrity_tag`                     Detects corrupted or tampered
                                      packets
  -----------------------------------------------------------------------

Reliability mechanisms to consider: - Acknowledgement (ACK) for received
messages. - Timeout and bounded retransmission. - Duplicate message
detection using `message_id`. - Sequence checking and ordered display. -
Message integrity validation. - Buffering when a recipient is
temporarily unavailable. - Reconnection and session recovery. - Clear
delivery states such as sending, delivered, and failed.

The exact wire format, maximum message length, encryption scheme, and
retry limits remain implementation decisions.

------------------------------------------------------------------------

## 12. Floor Control --- One Speaker at a Time

For the proposed group PTT mode, implement a shared floor-control
mechanism rather than relying only on disabling the local button.

### 12.1 Expected behavior

-   A participant requests the floor before transmitting speech.
-   The session coordinator or agreed protocol grants the floor to one
    participant.
-   All devices reflect the same speaker/locked state.
-   Other participants' PTT controls are disabled while the floor is
    occupied.
-   The floor is released after the speaker completes the turn or a
    defined failure/timeout occurs.

### 12.2 Cases to handle

-   Two participants request the floor at nearly the same time.
-   The current speaker disconnects unexpectedly.
-   The speaker's app is killed or loses connectivity.
-   A floor-grant packet is delayed or duplicated.
-   A participant reconnects with stale session state.
-   A receiver misses a floor-release message.

### 12.3 Safety against stale locks

Use a lease or timeout strategy and session/sequence identifiers so a
disconnected speaker cannot hold the floor indefinitely. The group must
converge on one authoritative floor owner.

------------------------------------------------------------------------

## 13. UI/UX Specification

### 13.1 Overall visual direction

-   Modern, minimal, premium Android interface.
-   Dark navy/charcoal base with cyan or blue accents.
-   Green for connected/success states, amber for weak connection, and
    red for errors.
-   Clear typography, readable transcript text, and accessible touch
    targets.
-   Smooth but restrained animations.

### 13.2 Discovery screen

-   Show Bluetooth and Wi-Fi Direct indicators near the top.
-   Make the active transport clear.
-   Use a central scanning animation with nearby available devices
    arranged around it in a radial/circular discovery area.
-   Display device names and concise availability/connection status.
-   Let the user tap a device to send a connection request.
-   Avoid decorative top cards, unnecessary dashboards, and excessive
    panels.

### 13.3 Connected communication screen

-   Keep the interface focused on the conversation.
-   Show connected participants as simple names/avatars or compact
    inline items, not a row of large cards.
-   Show who currently holds the speaking turn.
-   Display connection state and useful signal-quality information.
-   Provide one large central circular **PUSH TO TALK** button.
-   Show a clear recording/transcribing/sending state.
-   Display recognized and received text in a readable transcript.
-   Show speaker, original language, and message status where useful.
-   Show TTS playback state without obscuring the transcript.

### 13.4 Explicit UI exclusions

-   Do not add top summary cards.
-   Do not add a "Speech into" label.
-   Do not clutter the main screen with unnecessary tabs, menus,
    dashboards, or panels.
-   Do not use cards as the primary way to show every connected
    participant.

### 13.5 Required UI states

-   Scanning.
-   No devices found.
-   Device available.
-   Request sent.
-   Incoming request.
-   Request accepted/rejected.
-   Connecting.
-   Connected.
-   Weak connection.
-   Disconnected/reconnecting.
-   Floor requested/granted/occupied/released.
-   Recording.
-   Transcribing.
-   Sending.
-   Delivered.
-   Delivery failed.
-   TTS playing/finished/failed.
-   Emergency alert received.

------------------------------------------------------------------------

## 14. Privacy and Security

Security design must be decided and tested before release: - Pair only
with devices explicitly accepted by the user. - Authenticate
participants within a session. - Protect messages in transit using an
appropriate authenticated encryption design. - Avoid exposing recognized
speech to unrelated nearby devices. - Validate packet sizes and message
contents. - Handle permissions transparently. - Store only the history
needed by the product; define whether transcripts persist after a
session. - Provide a way to end a session and disconnect participants. -
Do not claim end-to-end encryption unless key establishment,
authentication, and implementation have been reviewed and tested.

------------------------------------------------------------------------

## 15. Android Implementation Considerations

Implementation areas to investigate: - Android microphone and
nearby-device permissions for the target SDK. - Bluetooth discovery,
pairing, and connection APIs. - Wi-Fi Direct APIs and device-specific
behavior. - Audio capture and audio-focus management. - Offline model
loading and inference runtime. - Background execution and lifecycle
handling. - Notifications and emergency alert behavior, if required. -
Battery and thermal management. - Compatibility across the Android
versions and phone models used in testing.

The exact programming language, architecture pattern, libraries, and
minimum Android version have not yet been finalized in the discussed
project details.

------------------------------------------------------------------------

## 16. Performance Evaluation and Benchmarks

The problem context included the following evaluation dimensions:

  -----------------------------------------------------------------------
  Metric                              What to measure
  ----------------------------------- -----------------------------------
  STT WER                             Word error rate across supported
                                      languages and test conditions

  TTS intelligibility                 Human or standardized assessment of
                                      spoken output clarity

  RTF                                 Inference time divided by the
                                      duration of input audio

  Peak RAM                            Maximum memory consumed during
                                      model loading and inference

  APK size                            Installable application package
                                      size

  Idle CPU                            CPU use while connected but not
                                      actively speaking

  Latency                             Time from end of speech to
                                      transcript delivery and TTS start

  Delivery reliability                Successful delivery rate under
                                      representative conditions

  Reconnection time                   Time to recover after a temporary
                                      link loss

  Battery/thermal behavior            Energy use and device temperature
                                      during extended operation
  -----------------------------------------------------------------------

### Suggested test conditions

-   Quiet room.
-   Moderate background noise.
-   Different speakers and accents.
-   Short and long utterances.
-   Each supported language.
-   Weak/unstable local wireless connection.
-   Multiple participants, if group mode is implemented.
-   Repeated sessions to test memory leaks and stability.

Record actual measurements. Do not insert estimated or advertised
numbers as measured results.

------------------------------------------------------------------------

## 17. Testing Plan

### 17.1 Functional tests

-   Device discovery works.
-   Pairing request and acceptance work.
-   Rejected requests do not establish a session.
-   STT returns text for supported languages.
-   Text reaches the intended recipients.
-   Receiver displays the correct text and language.
-   TTS plays in the correct original language.
-   PTT states update correctly.
-   Only one participant owns the floor in group half-duplex mode.

### 17.2 Reliability tests

-   Packet loss and retransmission.
-   Duplicate packet handling.
-   Out-of-order packet handling.
-   Disconnect during speech.
-   Disconnect during transmission.
-   Receiver reconnects after temporary loss.
-   Speaker exits while holding the floor.
-   Simultaneous floor requests.

### 17.3 Performance tests

-   Cold model startup.
-   Warm inference latency.
-   Peak memory.
-   CPU and battery use.
-   APK and model package sizes.
-   Long-running session stability.

### 17.4 Security tests

-   Unaccepted device cannot join.
-   Session messages are protected.
-   Invalid packets are rejected.
-   A disconnected or unauthorized participant cannot retain control of
    the session.

------------------------------------------------------------------------

## 18. Risks and Mitigations

  -----------------------------------------------------------------------
  Risk                    Impact                  Mitigation
  ----------------------- ----------------------- -----------------------
  STT model too large     High storage/RAM use    Evaluate quantized and
                                                  language-specific
                                                  options; benchmark
                                                  before selection

  Poor recognition in     Incorrect transcript    VAD tuning, microphone
  noisy environments                              tests, confidence
                                                  handling, and
                                                  noise-condition
                                                  evaluation

  TTS language mismatch   Incorrect spoken output Carry language metadata
                                                  with every message and
                                                  validate model/voice
                                                  mapping

  Android device          Different connection    Test on multiple
  fragmentation           behavior                Android models and OS
                                                  versions

  Wireless link drops     Missing messages        ACKs, retries,
                                                  buffering, reconnection
                                                  and delivery status

  Simultaneous PTT        Overlapping speakers    Shared floor-control
  requests                                        protocol

  First-time model setup  User cannot start       Preload or transfer
                          immediately offline     model packages and
                                                  explain setup
                                                  requirements

  Battery/thermal load    Poor extended-use       Optimize inference,
                          experience              reduce idle work, and
                                                  benchmark long sessions

  Confusion between       Requirement mismatch    Map each mode directly
  half/full duplex                                to the official problem
                                                  statement
  -----------------------------------------------------------------------

------------------------------------------------------------------------

## 19. Proposed Development Phases

### Phase 1 --- Requirement freeze

-   Recheck the official CH-78 statement.
-   Confirm required languages and communication modes.
-   Confirm whether multi-user group mode is allowed or expected.
-   Define the minimum demonstrable feature set.

### Phase 2 --- Model feasibility

-   Test STT and TTS candidates independently.
-   Verify licensing and language overlap.
-   Benchmark model size, RAM, latency, and quality on target phones.
-   Select the runtime and packaging approach.

### Phase 3 --- Device connectivity

-   Build device discovery and connection.
-   Test Bluetooth and/or Wi-Fi Direct.
-   Implement session establishment and disconnect handling.

### Phase 4 --- Speech pipeline

-   Integrate audio capture, VAD, STT, language metadata, and TTS.
-   Test offline operation with network access disabled.

### Phase 5 --- Messaging and floor control

-   Implement message protocol, ACKs, retries, deduplication, and
    ordering.
-   Implement one-speaker-at-a-time floor control for group mode, if in
    scope.

### Phase 6 --- UI integration

-   Implement radial discovery, connection status, PTT, transcript, and
    playback states.
-   Test usability on actual phone screens.

### Phase 7 --- Validation and demo

-   Run language, noise, connectivity, reliability, security, and
    performance tests.
-   Prepare a repeatable offline demonstration.
-   Document measured results and known limitations.

------------------------------------------------------------------------

## 20. Demonstration Plan

A clear demonstration can follow this sequence:

1.  Show two Android phones with iTantra installed.
2.  Disable mobile data and Wi-Fi internet access; retain only the
    selected local device-to-device transport.
3.  Show nearby-device discovery.
4.  Send and accept a connection request.
5.  Confirm the connected state and active transport.
6.  Press and hold PTT on the first phone and speak in a supported
    language.
7.  Show the recognized text on the sender.
8.  Show the same text arriving on the receiver.
9.  Demonstrate local TTS playback on the receiver in the original
    language.
10. Demonstrate the speaking lock by attempting to request the floor
    from the other phone while the first speaker owns it.
11. Release the floor and demonstrate the second phone speaking.
12. Show benchmark results collected from the actual devices.

If multi-user group mode is implemented, repeat the demonstration with
more than two phones and show that every accepted participant receives
the same message.

------------------------------------------------------------------------

## 21. Current Decisions and Open Questions

  -----------------------------------------------------------------------
  Area                    Current understanding   Status
  ----------------------- ----------------------- -----------------------
  Project name            iTantra                 Chosen

  Hackathon/problem       SHORE Hackathon 2026,   Provided in project
                          CH-78                   context; verify exact
                                                  official wording

  Platform                Android                 Chosen

  Offline inference       STT and TTS on each     Core requirement
                          device                  

  Language target         At least 10 Indian      Target; exact list
                          languages               pending

  STT model               IndicConformer          Not finalized
                          candidate               

  TTS model               Tiny Voca Indic         Not finalized
                          candidate               

  Inference runtime       sherpa-onnx/ONNX        Not finalized
                          discussed               

  Transport               Bluetooth and/or Wi-Fi  Primary/fallback
                          Direct                  strategy pending

  Communication scope     Two-device baseline;    Confirm against
                          group mode proposed     official brief

  Duplex behavior         PTT half-duplex         Must reconcile with
                          proposed; full-duplex   official requirement
                          also mentioned in       
                          problem context         

  Floor control           One speaker at a time   Proposed
                          for group PTT           

  Emergency alerts        Priority playback       Verify exact official
                          requirement discussed   behavior

  UI                      Minimal dark UI, radial Direction chosen
                          discovery, central PTT, 
                          transcript              

  Encryption              Required design         Scheme and
                          consideration           implementation pending

  Android minimum version Not specified           Pending

  Programming             Not specified           Pending
  language/framework                              

  Model distribution      Local model on every    Packaging approach
                          device                  pending
  -----------------------------------------------------------------------

------------------------------------------------------------------------

## 22. Final Project Summary

iTantra is designed as a fully offline, multilingual Android
communication application. It uses on-device speech recognition to
convert a user's speech into text, transmits that text over a local
Bluetooth or Wi-Fi Direct connection, and uses on-device text-to-speech
on recipient phones to reproduce the message in its original language.

The key engineering challenges are selecting models that balance
language coverage, accuracy, size, and latency; implementing dependable
nearby-device communication; coordinating speaking turns where
half-duplex group PTT is used; and validating the application on real
Android hardware.

The project should be judged using measured speech quality, latency,
resource consumption, connectivity reliability, and successful offline
operation---not only by whether a basic demo works.

------------------------------------------------------------------------

## 23. Reference Links for Candidate Models and Runtime

These links were discussed as starting points for evaluation. They are
not endorsements or proof that the models meet every project
requirement.

-   IndicConformer multilingual STT:
    https://huggingface.co/ai4bharat/indic-conformer-600m-multilingual
-   IndicConformer sherpa-onnx conversion candidate:
    https://huggingface.co/parismitaglobalsolutions/indicconformer-sherpa-onnx
-   Tiny Voca Indic TTS candidate:
    https://huggingface.co/RL10x/tiny-voca-indic-30m

Before using any model or repository, verify the current license, model
card, supported languages, model files, runtime compatibility, and
redistribution conditions.
