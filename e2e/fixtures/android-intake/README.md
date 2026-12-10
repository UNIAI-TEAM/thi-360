# Isolated native intake fixtures

Client attestation (`NativeFixture`, `NativeWebPeer`, `intakeDeviceFixture`, `NativeEnrollment.plist`, `Thi360-Client-Proof`) was removed by user decision on 2026-12-10 (`UNI-3151`). Support intake channels are now resolved server-side from the authenticated session (`LoginChannel.WEB` → `WEB`; `LoginChannel.MOBILE` + `Thi360-Platform: ANDROID|IOS`) and checked against `OpsChannelPolicy` (published receipt + channel switch).

## Verification scripts retained here

- `build_file_fixture.py` and `filefixture/`: offline evidence inspection test provider that accepts only the repository's sample PDF/PNG digests on an isolated loopback stack.
- `verify_web_reader.py`: checks archived local WEB → Android run evidence (`python -B e2e/fixtures/android-intake/verify_web_reader.py <run-directory>`).
- `ios-speech/SpeechReceiptProbe.m` and `ios-speech/read.py`: VoiceOver incoming-message check on an isolated iOS simulator build against `http://127.0.0.1:23106` and `http://127.0.0.1:23104`.
