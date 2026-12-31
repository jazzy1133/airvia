package selftests

import org.junit.Test

/**
 * Runs the standalone self-test programs in this package tree as JUnit tests
 * (`./gradlew testDebugUnitTest`). Each program prints PASS/FAIL lines and
 * throws if any check failed. To add one: drop `<name>.kt` in its own
 * `selftests.<name>` package with a `main()` and call it from here.
 */
class SelfTests {
    @Test fun alacEncoder() = selftests.alacencoder.main()
    @Test fun discoveryMerge() = selftests.discoverymerge.main()
    @Test fun features() = selftests.features.main()
    @Test fun raopKodi() = selftests.raopkodi.main()
    @Test fun resampler() = selftests.resampler.main()
    @Test fun speakerWire() = selftests.speakerwire.main()
    @Test fun keyFallback() = selftests.keyfallback.main()
    @Test fun ap2() = selftests.ap2.main()
    @Test fun notificationText() = selftests.notificationtext.main()
}
