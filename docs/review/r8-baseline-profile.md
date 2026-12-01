# R8 and baseline profile (opt-in)

Release builds keep `isMinifyEnabled = false` by default (`app/build.gradle.kts`).

To experiment with shrinking locally:

```bash
./gradlew :app:assembleRelease -Ptgwatch.enableR8=true
```

Before enabling R8 in CI or publication:

1. Fill `app/baseline-prof.txt` with real startup/profile data (Macrobenchmark or
   Android Studio Baseline Profile Generator).
2. Extend `app/proguard-rules.pro` with keep rules for reflection-heavy paths
   (backup codec, MQTT, regional JSON).
3. Run the full release gate: unit tests, instrumented checks, signed APK size
   budget, and upgrade smoke.

Do not flip `tgwatch.enableR8=true` in production CI until the above passes on a
release candidate tag.