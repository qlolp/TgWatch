# AGP 9 / SDK 37 — follow-up (отдельная ветка)

Это **короткая памятка** для будущей работы. Текущая ветка `cursor/radical-upgrade-wave0-684e`
и production `main` **не меняют** версии AGP, Gradle, `compileSdk` или `targetSdk`.

Полный протокол spike уже описан в
[2026-10-26-sdk37-agp9-spike.md](2026-10-26-sdk37-agp9-spike.md): выбор AGP 9.2.1 +
Gradle 9.4.1, compileSdk 37, встроенный Kotlin, сохранение `targetSdk` 36 (phone) /
35 (Wear).

## Когда открывать отдельную ветку

Только после закрытия релизных gates 1.27.x и **без** смешивания с evidence-stack
gates ([`../superpowers/specs/2026-12-01-evidence-stack-gates.md`](../superpowers/specs/2026-12-01-evidence-stack-gates.md)).

## Checklist ветки `feat/agp9-sdk37` (имя примерное)

- [ ] Прочитать spike doc целиком; зафиксировать базовый тег исходников.
- [ ] Обновить wrapper, AGP, `compileSdk` / Build Tools по таблице spike — **не** трогать
      `version.properties` до отдельного release PR.
- [ ] Убрать legacy `org.jetbrains.kotlin.android` из Android-модулей; JVM-модуль
      `:probe-core` сохраняет свой Kotlin plugin.
- [ ] `bash scripts/ensure-android-sdk.sh` + полный gradle gate из spike (probe-core,
      app, wear, lint, SBOM).
- [ ] Прогнать Android matrix API 26/29/35/36 + Wear на CI; задокументировать
      регрессии runtime (не только `gradlew help`).
- [ ] **Не** объявлять production release или F-Droid bump до signed upgrade smoke
      на кандидат-теге.
- [ ] Draft PR со ссылкой на этот файл и spike; merge в `main` только после green CI
      без временных `android.builtInKotlin=false` флагов.

## Явно вне scope AGP-ветки

- Compose, Room, R8-by-default, coroutine NetworkProbe rewrite.
- iOS toolchain (отдельный `docs/ios/toolchain.md`).