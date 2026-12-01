# Evidence-gated stack modernization (Wave 4)

Статус: **нормативные пороги** — без этих измерений следующие крупные смены стека
не начинаются в `main`. Wave 4 не меняет AGP/Kotlin, не включает R8 по умолчанию и
не переносит UI на Compose.

Связанные артефакты:

- База аллокаций истории: `scripts/history-allocation-baseline.sh`,
  `HistoryPreparationAllocationTest`, `historyRetentionHeapTest` в `app/build.gradle.kts`.
- Опт-in R8: [docs/review/r8-baseline-profile.md](../../review/r8-baseline-profile.md).
- Сеть/OEM: [docs/power-validation.md](../../power-validation.md).
- Пины TLS: [docs/pinning.md](../../pinning.md) (измеренные SPKI, без «угаданных» пинов в релизе).

## Остаётся отклонённым (пересмотр только через отдельный RFC)

| Предложение | Позиция Wave 4 |
| --- | --- |
| **Jetpack Compose / Glance** | Отклонено: текущий View-based UI покрыт lifecycle-, TalkBack- и large-font проверками; миграция без новой пользовательской ценности не планируется. |
| **Hilt / Koin** | Отклонено: policies и adapters уже тестируются без контейнера. |
| **Sentry / ACRA** | Отклонено: только opt-in HTTPS collector пользователя после согласия ([development-roadmap.md](../../development-roadmap.md)). |
| **Удалённый `dc.json`** | Отклонено: нужны trusted source, rollback и fallback; сейчас embedded DC + локальная диагностика. |

---

## Gate A — Room / SQLite history indexes

**Не вводить Room, SQL-индексы или отдельный history-файловый движок**, пока все
пункты ниже не задокументированы на **одном** release-кандидате (тег + CI run id).

### A1. Память (host JVM + tight heap)

| Метрика | Порог | Как измерить |
| --- | --- | --- |
| `uncachedPerCall` при канонизации 65k строк | `< 4 MiB` на вызов | `HistoryPreparationAllocationTest` (уже в CI unit) |
| `cachedPerCall` при cache hit | `< 1024` байт/вызов | тот же тест |
| `statsHitPerCall` warm lookup | `< 1024` байт/вызов | тот же тест |
| 65k retention под 64 MiB heap | **0 failures** | `./gradlew :app:historyRetentionHeapTest` |

Команда фиксации базовой линии: `bash scripts/history-allocation-baseline.sh`.
Сравнение до/после: сохранить вывод `HOST_65K retainedBytes=…` и отчёт
`historyRetentionHeapTest`; регрессия — любое превышение порогов или OOM на 64 MiB.

### A2. Латентность агрегаций (p50 / p95)

На **физическом** устройстве с полным 90-дневным retention (или эквивалентным
синтетическим импортом ≥ 65k строк для одной цели):

| Операция | p50 | p95 |
| --- | --- | --- |
| Открытие экрана истории (cold) | ≤ 400 ms | ≤ 900 ms |
| Пересчёт rollup за 7 дней после invalidate cache | ≤ 250 ms | ≤ 700 ms |
| Экспорт CSV 7 дней | ≤ 2 s | ≤ 5 s |

Эмулятор допускается только как **smoke**; gate закрывается таблицей в
`power-validation.md` или приложением к issue #75 с моделью, API level и fingerprint.

### A3. Риск миграции

Перед схемой SQL:

1. **Воспроизводимый импорт**: TGWB v4/v5 + CSV v3 проходят `scripts/validate-contracts.sh`
   и round-trip без потери epochs/revision.
2. **Rollback**: один релиз с feature flag OFF по умолчанию; откат = переключение
   флага без потери записанных legacy-файлов.
3. **План миграции** в отдельной ветке с instrumented тестом на Direct Boot и
   encrypted backup exclusion policy (секреты и webhook/MQTT не в SQL plaintext).

**Gate A closed:** три подпункта с evidence в PR + зелёный `history-allocation-baseline.sh`
на том же коммите.

---

## Gate B — Coroutine rewrite of `NetworkProbe`

**Не заменять** `:probe-core` executor/blocking IO на coroutines в production, пока:

### B1. Поведенческая эквивалентность

| Инвариант | Доказательство |
| --- | --- |
| `ProbePermit` / `finished()` при timeout и `Future.cancel` | `ProbeAdmissionTest`, `ProbeInterruptionTest` зелёные **до и после** |
| Закрытие socket/HTTP при отмене | `ProbeCancellation` + integration на API 29/35 |
| PRIMARY 16 + SECONDARY 3 не превышаются под нагрузкой | `DiagnosticSnapshot` + stress: 20 параллельных custom + Telegram |

### B2. Stop / overlap

На device matrix (минимум Pixel + один OEM из #75):

- Нет второго physical probe на тот же `key`, пока permit активен.
- `MonitorService` stop/teardown не оставляет `primary_busy > 0` через 30 s
  (лог `ScheduleDiagnostics` + adb dump).

### B3. Производительность

p95 **probe wall time** (Telegram primary, профиль «balanced») не хуже baseline ±10%
на той же сети; измерение 24 h, n ≥ 200 checks.

**Gate B closed:** shadow branch с `NetworkProbe` coroutine-адаптером, все B1 тесты
+ OEM note; merge только после side-by-side метрик.

---

## Gate C — Custom HTTPS slots beyond five

Текущий лимит: `custom` … `custom5` (5 слотов). Расширение слотов **или** рост
admission требует:

### C1. Admission 16 + 3

| Ресурс | Текущий лимит | Условие расширения |
| --- | --- | --- |
| `ProbeAdmission.PRIMARY_LIMIT` | 16 | Доказать, что worst-case 8 активных custom **не** starve Telegram (multiservice план, `stuckCustomDoesNotDelayTelegram`) |
| `ProbeAdmission.SECONDARY_LIMIT` | 3 | Regional + extras не превышают 3 steady-state на OEM sleep |

Предлагаемое **новое** число слотов (например 8) допускается только если synthetic
load test показывает `primary_busy ≤ 14` при 8 custom + matrix + whatsapp + telegram.

### C2. Battery matrix

Заполнены **≥ 3** строки в [power-validation.md](../../power-validation.md) с
**done** статусом: Pixel representative, Samsung, Xiaomi/HyperOS (или эквивалент).
Для каждой: daily mAh, p50/p95 check interval, max gap при Doze.

### C3. Storage / UI

Bounded storage per target (CSV epochs) остаёт ≤ существующих cap; UI список
дополнительных целей проходит TalkBack и 1.5× font на API 35.

**Gate C closed:** issue с таблицей power-validation + нагрузочный лог admission.

---

## Gate D — R8 / minify by default

См. [r8-baseline-profile.md](../../review/r8-baseline-profile.md). Кратко:

1. `app/baseline-prof.txt` — **реальные** startup/profile данные, не placeholder.
2. `proguard-rules.pro` покрывает backup codec, MQTT, regional JSON (reflection paths).
3. Release gate на кандидат-теге: unit + instrumented + signed APK size budget +
   `./gradlew :app:assembleRelease -Ptgwatch.enableR8=true` без регрессий.
4. **Не** включать `isMinifyEnabled = true` в default `release` build type в CI,
   пока все четыре пункта не записаны в release notes RC.

**Gate D closed:** один опубликованный RC с `enableR8` в workflow (opt-in job), не в default assemble.

---

## Gate E — iOS MQTT (parity skeleton → production)

Wave 4 landing: типы + UI experimental + disabled-by-default publisher.

Следующий gate перед реальным MQTT/TLS на iOS:

1. Паритет с Android redaction (host label only in UI; topic/credentials never in backup).
2. Unit + instrumented: disabled never opens sockets; enabled uses same deadline семантика, что webhook.
3. Опционально: broker fixture в CI (аналог `mqttTlsIntegrationTest`).

---

## Checklist before merging stack-modernization PRs

- [ ] Evidence file или CI artifact id приложен к PR.
- [ ] Ни один gate не «закрыт» эмулятором там, где требуется device.
- [ ] Compose / Hilt / Sentry / remote dc.json в diff отсутствуют, если PR не RFC-исключение.
- [ ] `version.properties` и default R8 без изменений, если PR не release manager.