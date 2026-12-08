# Enrolled Android emulator for intake tests

This fixture runs against an isolated development realm, PostgreSQL, Redis and evidence bucket. It uses a separate devDebug APK; no enrollment source is added to normal Android or backend artifacts.

1. Create a short-lived TLS server keystore and export only its public certificate, with IP SANs for `10.0.2.2` and `127.0.0.1`, to `apps/android/app/build/generated/intake-lease/public/intake-server.der`. Build the devDebug app and instrumentation APKs with `-PintakeDeviceFixture=true`. Install on the disposable emulator; compare the installed APK digest with the build output.
2. Run `DeviceEnrollmentInstrumentedTest#reportPublicCertificate`. The ordinary app creates a P-256 key in Android Keystore. Decode the returned **public** certificate to `DEVICE_CERT`; the private key stays on the device.
3. Start `nativefixture.NativeFixture` with the test classpath, verified inspection fixture, public test publication catalog, isolated queue, pinned device certificate and temporary server keystore. The issuer listens only on host loopback port 23841. It authenticates the enrolled device over TLS before issuing a short-lived assertion for one method and path. For support or refresh, it checks the live mobile session, holder binding and learner; login still requires the normal learner credentials. The app signs the assertion and the ordinary server verifier consumes the challenge.
4. Point the emulator's ordinary API origin (`http://10.0.2.2:8080`) to the loopback fixture. Sign in through `DeviceEnrollmentInstrumentedTest#signInToLeasedRealm`. Run the receipt writer, then sign in again as the same learner and run the fresh reader; switch to the second learner on the same emulator for the refusal test. Compare ticket/message/file IDs, two distinct session fingerprints and persisted rows. For process-death tests, drop one marked ticket POST before forwarding or after the server returns its durable receipt.
5. For web-to-app verification, use the same live stack, two new test learners, the approved WEB test issuer and `NativeWebPeer`. Run `web-native-receipt.spec.ts` with those accounts. Give Android only the resulting IDs, run ID and API origin; authenticate independently before reading the files. A native-only receipt cannot stand in for the web writer.

Stop the fixture and erase its temporary TLS keystore, device enrollment and test volumes after the readers finish. Record hashes, counts and IDs only. A working fixture does not approve a production issuer or publish a production intake policy.

For a local WEB → Android run, check the archived evidence without starting the stack again:

```powershell
python -B e2e/fixtures/android-intake/verify_web_reader.py <run-directory>
```

This compares the web receipt with both native results and checks the owner IDs, file reads and denials in the server log. It does not verify iOS. When preparing a new run, inspect the local Compose images first and use `up --pull never --no-build`; use dedicated test volumes so the existing stack keeps its data.

For the screen and accessibility checks, use an API 34 test device and the enrolled build. `SupportDeviceLayoutTest` takes screenshots of the form with the keyboard open and the send action visible after dismissal. Set the device to 360×640, 412×915, 840×720 and 1280×800 at 160 dpi, font scale 1.4; pass `locale=VI|EN` and `theme=LIGHT|DARK`. Restore the device settings after the run.

`SupportSpeechInstrumentedTest` requires the installed TalkBack service and the test APK's speech engine. Use an isolated emulator, select the test engine and restore the previous engine when finished. The test relay replaces one successful source-list response with a 503. The test must observe TalkBack requesting the error announcement and the real receipt announcement after a successful reply. The engine logs only predefined markers, never general speech text; this checks what TalkBack asks to say, not audio quality.

If the previous test inspection JAR is unavailable, build the provider in this directory from source. Run `python -B e2e/fixtures/android-intake/build_file_fixture.py <fixture-output>` with Java 21 after packaging the candidate backend. It compiles against the JAR's own dependencies offline, checks both repository samples, wrong MIME, modified bytes, bucket separation, profile and expiry, and writes the provider plus input hashes. It accepts only the two known sample digests. Nothing in this directory is installed in a normal backend.

The provider requires the disposable loopback project, dedicated evidence bucket and unexpired lease described above. `PrivateBucket` checks that storage is empty before creating that bucket and verifies anonymous listing is denied.

## One web writer, two enrolled native devices

For the final test, also give the fixture process `HT_IOS_CERT`: the **public** P-256 leaf certificate of the separately provisioned iOS app holder. Start the existing private bootstrap with `HT_LEASE_INTEROP=1` and the two disposable learner names. Keep the API, issuer, web, DB, bucket and accounts alive until **both** readers finish. No production component registers this issuer. Without that optional certificate iOS stays closed; the server rejects a shared holder key. Android uses its existing port 23841. The independently pinned iOS holder uses port 23842. Each peer has its own assertion signing key and session binding, and neither is selected by a client-supplied platform value. The test TLS server certificate must cover the loopback address with a CA trusted by the iOS simulator. No device private key belongs in the application bundle or in the test report.

In the disposable iOS build checkout, generate the public plist for the bundle before XcodeGen. `TEST_RESOURCES` below is the Resources directory **in this test build only**. Provision the matching identity into the app's Keychain separately. Do not package the plist in normal releases:

```sh
python3 e2e/tests/operations/ios_receipt.py plist "$HT_IOS_CERT" "$TEST_RESOURCES/NativeEnrollment.plist"
```

The controller below runs on the Mac, with access to the enrolled Android emulator (`adb -s`) and Xcode simulator. The host web/API and iOS issuer must reach that same private stack at 127.0.0.1:23104, :23106 and :23842. The Android emulator's existing dedicated API relay at 10.0.2.2:8080 and issuer at :23841 must reach it too. Use the enrolled Android app and instrumentation APKs built for this run. Supply their recorded SHA-256; the controller hashes the *installed* copies. The prepared Thi360Dev project must include the iOS draft and the generated mobile contract for this candidate. Set `COMPOSE_PROJECT_NAME=uni3030-web-positive-r1`, `HT_A_USER`, `HT_B_USER`, `HT_A_PASSWORD`, `HT_B_PASSWORD` in the test environment. Use `--register-accounts` only when creating the two new, allowlisted test accounts in this run.

```sh
python3 e2e/tests/operations/read_web_on_devices.py --register-accounts \
  --web-output "$RUN/web" --serial "$ADB_SERIAL" --simulator "$SIM_ID" \
  --apk-sha256 "$APP_SHA" --test-apk-sha256 "$TEST_APK_SHA" \
  --derived "$RUN/DerivedData" --result "$RUN/reader.xcresult" --packet "$RUN/devices.json"
```

The output directory for the Chromium writer must be new. The command requires exactly one passing writer test, reads the single resulting receipt, signs A and B into Android separately and checks both reader tests, then runs the iOS reader against that same receipt. It writes the packet only after the named iOS test passed in the new xcresult. For a separately controlled live run, `ios_receipt.py read` accepts `--receipt`, `--run-id`, `--simulator`, `--derived` and `--result`; it never creates a ticket. A host HTTP client, old device logs or two successful runs on different databases cannot substitute for this run. Record the candidate SHA and build inputs alongside the packet and retain only redacted logs.

For `SupportFlowUITests/testAccessibleReturnToOrigin` on the same stack, first give learner A a real order and scored attempt from the web: from `e2e`, run `pnpm exec playwright test -c fixtures/ios-support/playwright.config.ts` with `HT_A_USER`, `HT_A_PASSWORD` and `THI360_WEB_URL=http://127.0.0.1:23104`. Pass `orderCode` and `attemptId` from its `w5-origins.json` attachment to the UI test as `TEST_RUNNER_HT_ORDER_CODE` and `TEST_RUNNER_HT_ATTEMPT_ID`. It creates no support ticket.

For the separate iOS **incoming message** speech check, use another disposable W5 lease and a fresh A account. In that private copy only, add `ios-speech/SpeechReceiptProbe.m` to the Thi360 app target before XcodeGen; keep it and the holder plist out of ordinary builds. Build for testing. Supply the private account environment and run:

```sh
python3 -B e2e/fixtures/android-intake/ios-speech/read.py --simulator "$SIM_ID" --locale vi \
  --xctestrun "$TEST_PLAN" --public-der "$IOS_PUBLIC_DER" --result "$RUN/incoming.xcresult" --packet "$RUN/speech.json"
```

The UI test opens a thread with existing messages, then an independently authenticated learner session adds a public message to that ticket. The controller enables real VoiceOver on the enrolled simulator after initial history appears. Two refreshes must yield exactly one completed localized “New message” announcement and one visible copy of the new ID. The packet contains server IDs, not message text or credentials. The observer ignores general speech. The sender's own receipt announcement and a screenshot of the new message do not qualify. The fixture requires Xcode 27.1 and a simulator whose VoiceOver onboarding is complete.
