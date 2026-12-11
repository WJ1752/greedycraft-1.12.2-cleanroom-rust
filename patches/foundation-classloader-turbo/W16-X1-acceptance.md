# Wave 16-X1 acceptance

Completed 2026-12-11 without subagents. Writes were limited to this patch directory and atomic installation of the specified Foundation JAR.

- Raised DirectZipClassReader.IDLE_NANOS from 25 to 120 seconds. releaseIdleNow remains unchanged and bypasses the idle threshold.
- Extended the existing TurboTests idle-release fixture with four checks: exact timeout, retention after 85 seconds, original handle retention, and background release after 121 seconds. Timestamps are simulated; no long sleeps are needed. Existing immediate release, in-flight stream, lazy reopen and concurrent release checks passed.
- TransformedClassCache remains VERSION 4 with zero IClassTransformer references and checkPureTransformer(Object). releaseIdleResources still calls releaseIdleNow, releases the mapped view and closes/nulls input. readInput transparently reopens the channel. Existing release/unmap/reopen and child-classloader regression checks passed.
- Checked build_classcache_v4.py --help, updated its expected input hash to the installed previous-wave artifact, then ran python patches/foundation-classloader-turbo/build_classcache_v4.py --apply once. Installation used the existing staged/fsynced, same-filesystem atomic replacement with hash guards.

## Results

- ClassCacheTests: 283 checks passed.
- TurboTests: 21,615 checks passed.
- Total: 21,898 checks passed.
- ASM BasicVerifier: cache/integration 6 classes and 140 methods; turbo Foundation 9 classes; BetterFps 3 classes; patched delegate 27 methods.
- JDK 25.0.5.1 java -Xverify:all enabled throughout the complete test round.
- After installation, reused both existing ASM verification functions directly against foundation-0.22.2.jar and loaded/reflected 14 related classes with -Xverify:all, checking their runtime code sources against the installed path. Installed VERSION, Object entry point and timeout checked by reflection. No second full test round was run.
- Installed JAR is SHA-identical to the fully tested candidate. ZIP entries compared against the installation baseline: only top/outlands/foundation/boot/DirectZipClassReader.class changed; TransformedClassCache and TransformerDelegate remain byte-identical.
- No real Minecraft startup timing was performed.

Input SHA-256: aa1c5a4b8e773a2f09d9b8c2327a180776593b9fd364eef4f9b38a9605dc31c9

Installed SHA-256: 727d2483ecfd35dee062c7f4897907860d936861f76f335a933de55935a80729

Evidence: classcache-v4-test-results.txt, classcache-v4-verification.json and wave16-x1-installed-verification.json. Post-install verifier source is retained at classcache-build/v4/InstalledVerification.java. No commit/push was attempted under the X-1 directory-only write scope.
