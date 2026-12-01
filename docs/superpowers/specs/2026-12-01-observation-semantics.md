# Семантика наблюдений / Observation semantics

Статус: Wave 0 — нормативный контракт для кроссплатформенной аналитики и фикстур.
Не заменяет продуктовые UX-тексты; задаёт общие определения для Android, iOS, CSV и
webhook.

## ProbeStatus / статус пробы

Канонические значения в interchange (CSV, JSON webhook v1+, iOS `ProbeStatus`):

| Wire | RU (кратко) | EN | Смысл |
|------|-------------|-----|--------|
| `OK` | Доступен | Reachable | Сервис отвечает по критериям цели |
| `PARTIAL` | Частично | Partial | Ограниченная или неполная доступность |
| `DOWN` | Недоступен | Down | Цель недоступна (legacy `TG_DOWN` → `DOWN` в JSON v1+) |
| `NO_NETWORK` | Нет сети | Offline | Измерение не выполнено из‑за отсутствия сети у устройства |
| `UNKNOWN` | Нет данных | Unknown | Интервал без подтверждённого измерения (gap) |

Источники типов:

- iOS: `ProbeStatus` в `ios/TgWatchCore/Sources/TgWatchCore/ProbeModels.swift`
- Android: множество `Timeline.kinds` и нормализация в `app/src/main/java/ru/tgwatch/Timeline.kt`
- Webhook allowlist: `WebhookStatuses.normalize` в `app/src/main/java/ru/tgwatch/WebhookEvent.kt`

`UNKNOWN` — не outage и не «зелёный» uptime; это отсутствие наблюдения.

## CoverageStats — оценка сервиса (service assessment)

**RU:** Доля окна, в которой есть измеренная оценка **доступности сервиса** (OK, DOWN,
PARTIAL). Время **без сети** (`NO_NETWORK` / `offlineMs`) **не входит** в числитель и
знаменатель availability; оно учитывается отдельно.

**EN:** Service-assessment window fraction: only OK + DOWN + PARTIAL time counts toward
assessed service state. Offline (`NO_NETWORK`) is excluded from availability math.

Реализация:

```3:17:app/src/main/java/ru/tgwatch/CoverageStats.kt
/** Service assessment coverage excludes offline time; all three parts share the selected window. */
data class CoverageStats(val assessedMs: Long, val offlineMs: Long, val unknownMs: Long,
    val windowMs: Long, val percent: Double?) {
    companion object {
        const val DAY_MS = 86_400_000L
        private const val MAX_PERCENT = 100.0
        fun from(stats: TimeStats, windowMs: Long): CoverageStats {
            require(windowMs >= 0)
            val assessed = listOf(stats.okMs, stats.downMs, stats.partialMs).fold(0L) { total, value ->
                total + value.coerceIn(0L, windowMs - total)
            }
            val offline = stats.offlineMs.coerceIn(0L, windowMs - assessed)
            val percent = if (assessed == 0L) null else assessed.toDouble() / windowMs * MAX_PERCENT
            return CoverageStats(assessed, offline, windowMs - assessed - offline, windowMs, percent)
        }
    }
}
```

Availability (доля OK среди **оценённого** сервисного времени), не путать с `CoverageStats.percent`:

- Android legacy: `TimeStats.uptimePercent` в `Timeline.kt` (OK / (OK + DOWN + PARTIAL)).
- iOS: `HistoryAnalytics.availability` — то же соотношение по интервалам OK vs
  assessed (OK + PARTIAL + DOWN); offline и unknown не входят в знаменатель availability.

```53:56:ios/TgWatchCore/Sources/TgWatchCore/HistoryAnalytics.swift
    public var availability: Double? {
        let assessed = duration(.ok) + duration(.partial) + duration(.down)
        return assessed > 0 ? duration(.ok) / assessed : nil
    }
```

## ObservationCoverage — полнота наблюдений (completeness)

**RU:** Сколько окна **наблюдалось** с любым исходом, включая offline. `NO_NETWORK`
считается наблюдением (устройство зафиксировало отсутствие сети). `UNKNOWN` — пробел
(completeness gap).

**EN:** Observation completeness: offline counts as observed; UNKNOWN is unobserved
gap time.

```3:20:app/src/main/java/ru/tgwatch/ObservationCoverage.kt
/** Observation completeness counts offline observations as data, unlike service-assessment coverage. */
data class ObservationCoverage(
    val observedMs: Long,
    val unknownMs: Long,
    val windowMs: Long,
    val percent: Double?,
) {
    val complete: Boolean get() = observedMs > 0L && unknownMs == 0L
    // ...
        fun from(stats: TimeStats, windowMs: Long): ObservationCoverage {
            // ...
            val observed = saturatingAdd(assessed, stats.offlineMs)
```

iOS `HistoryAnalytics.coverage` — доля окна **без** интервалов `.unknown` (см. ниже).

```58:61:ios/TgWatchCore/Sources/TgWatchCore/HistoryAnalytics.swift
    public var coverage: Double {
        let window = to.timeIntervalSince(from)
        return window > 0 ? max(0, min(1, 1 - duration(.unknown) / window)) : 0
    }
```

### Сводка соответствия iOS vs Android

| Метрика | Android | iOS `HistoryAnalytics` |
|---------|---------|------------------------|
| Service availability (OK / assessed) | `TimeStats.uptimePercent`, assessed = OK+DOWN+PARTIAL | `availability` |
| Assessed window fraction | `CoverageStats.percent` | (нет одноимённого типа; см. `CoverageStats` на Android) |
| Observation completeness | `ObservationCoverage.percent` | `coverage` |
| Offline в completeness | да (`offlineMs` в observed) | да (`.noNetwork` в интервалах) |
| Offline в availability | нет | нет |
| UNKNOWN | gap, не outage | gap; не импортируется в entries из CSV |

Построение интервалов на iOS: `HistoryCoverage.intervals` в
`ios/TgWatchCore/Sources/TgWatchCore/HistoryStore.swift` (свежесть, пробелы > lifetime →
unknown).

## Clock segment / rollback (arrival-order)

**RU:** При откате системных часов назад начинается **новый сегмент** (`clock_epoch`).
Наблюдения **до** отката не смешиваются со статистикой текущего сегмента. Порядок
определяется **порядком прихода** записей, а не сортировкой по `observedAt` задним
числом.

**EN:** Clock rollback starts a new epoch segment. Analytics use arrival-order:
entries with `observedAt` before the latest entry in the current segment are discarded
from the active segment (not merged across epochs).

Android:

- Новый epoch: `Timeline.clockRollback` → нулевая метка `UNKNOWN` с новым `clockEpoch`
  (`app/src/main/java/ru/tgwatch/Timeline.kt`).
- Текущий сегмент: `Timeline.current` фильтрует по максимальному `clockEpoch`.
- CSV v3: `clock_epoch`, `in_current_statistics`, `endpoint_revision` в
  `app/src/main/java/ru/tgwatch/TargetCsv.kt`.

iOS:

- `HistoryAnalytics.currentClockSegment` — при `entry.observedAt < last.observedAt`
  сегмент обнуляется (`ios/TgWatchCore/Sources/TgWatchCore/HistoryAnalytics.swift`).
- `HistoryCoverage.intervals` применяет ту же arrival-order семантику
  (`HistoryStore.swift`).

Записи с `at == until`, `UNKNOWN`, `latency_ms = -1` на Android — метаданные epoch,
не притворяются выполненной проверкой (`Observation.isEpochMetadata`).

## Interchange: CSV и webhook

- CSV v3 header (Android `TargetCsv`, iOS `HistoryCSV.header`): девять колонок; legacy
  пять колонок — только Telegram (`HistoryCSV.legacyHeader`).
- Webhook JSON v1 allowlist: `WebhookPayload.kt`, тест ключей `WebhookPayloadTest`.
- Webhook JSON v2: те же поля + `sent_at_ms`, `monitoring`, `is_stale`
  (`WebhookHeartbeatPolicyTest`).

Фикстуры и JSON Schema: `scripts/schemas/fixtures/`, `scripts/schemas/*.schema.json`.

## Явные не-утверждения (non-claims)

**RU / EN:**

1. **Корреляция ≠ причинность.** Совпадение по времени инцидентов разных целей,
   смены сети или региона не доказывает общую причину (см. также релизные заметки 1.27).
2. **Coverage / availability не гарантия SLA.** Проценты описывают сохранённые
   наблюдения в выбранном окне, а не вероятность или контрактную доступность.
3. **UNKNOWN не outage.** Пробел данных не эквивалентен DOWN.
4. **NO_NETWORK не оценка Telegram.** Это состояние канала мониторинга, не вердикт
   о сервисе.
5. **Webhook / CSV не содержат** приватных URL, токенов, тел HTTP или пользовательских
   имён вне allowlist (`WebhookPayload`, `TargetCsv`).

## Ссылки на код (эталон)

| Тема | Файл |
|------|------|
| CSV v3 encode/parse | `app/src/main/java/ru/tgwatch/TargetCsv.kt` |
| iOS CSV import/export | `ios/TgWatchCore/Sources/TgWatchCore/HistoryCSV.swift` |
| iOS analytics | `ios/TgWatchCore/Sources/TgWatchCore/HistoryAnalytics.swift` |
| iOS intervals / freshness | `ios/TgWatchCore/Sources/TgWatchCore/HistoryStore.swift` (`HistoryCoverage`) |
| Android timelines / stats | `app/src/main/java/ru/tgwatch/Timeline.kt` |
| Service assessment | `app/src/main/java/ru/tgwatch/CoverageStats.kt` |
| Observation completeness | `app/src/main/java/ru/tgwatch/ObservationCoverage.kt` |
| Webhook payload | `app/src/main/java/ru/tgwatch/WebhookPayload.kt` |
| iOS webhook shape | `ios/TgWatchCore/Sources/TgWatchCore/WebhookEvent.swift` |