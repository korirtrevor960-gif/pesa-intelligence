# Architecture decisions

| # | Decision | Reason |
|---|---|---|
| 1 | Manual dependency injection (no Hilt) | Avoids kapt/KSP overhead on an 8 GB dual-core development machine. Can be revisited. |
| 2 | GitHub Actions builds the debug APK on every push | The APK cannot be built in the AI workspace; CI spares the laptop and gives a downloadable APK. |
| 3 | Phone numbers masked in webhook payloads by default (e.g. `0712***678`) | Data minimisation. Full numbers will be a per-endpoint opt-in. |
| 4 | Single-user backend accounts (email + password) | Matches a personal finance product; multi-user can be added later. |
| 5 | Commit directly to `main` | Solo repository; CI still runs on every push. |
| 6 | Synthetic SMS fixtures, validated against real messages later | No real SMS were provided. Parser coverage of real-world templates is unproven until tested on actual messages. |
| 7 | Parser interface in `core/parser`, models in `core/model` | Keeps parsing pure Kotlin so it is unit-testable on the JVM without an emulator. |
| 8 | Money stored as integer cents | No floating point in any financial calculation. |
| 9 | Sideloaded APK distribution only | Google Play restricts SMS permissions to default SMS handlers and a few exceptions. |
