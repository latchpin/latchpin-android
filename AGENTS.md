# Latchpin development

Use the Android emulator for all device-level testing during development. Use the Google Pixel 7 as the reference device. Defer hands-on GrapheneOS testing until the user resumes it later. Continue development with emulator evidence and keep physical-device gates marked pending.

Use test-driven development for every feature and bug fix. First write a test for the expected behavior and see it fail for the intended reason. Make the smallest change that passes, then refactor with tests green. Include failure modes and privacy constraints. Verify every feature.

Run `./gradlew verifyCoverage lintDebug assembleDebug assembleDebugAndroidTest` before handing off. Maintain 100% line, branch, instruction, method and class coverage of production code. Do not lower the gate or exclude handwritten code. Keep device tests for Android behavior and document any hardware checks that remain unverified. Preserve the open decisions and stage gates in the feature map.
