<p align="center">
  <img src="docs/assets/rzmc-banner.jpg" alt="RZMC Minecraft server core" width="100%">
</p>

# RZMC Playit | Minecraft 26.3

[Русский](#ru) · [English](#en)

<a id="ru"></a>

## Русский

RZMC (Ruve Zove Mine Core) − независимая версия [Purpur](https://github.com/PurpurMC/Purpur) для серверов Minecraft Java Edition 26.3. Проект ориентирован на производительность, стабильность и честную игру с сохранением совместимости с экосистемой Paper и Bukkit.

### Оптимизация и стабильность

Мы исследуем избыточную нагрузку на сервер, улучшаем обработку сущностей, жидкостей, сна, экипировки, инвентарей, растений и генерации мира. Отдельно рассмотрены ошибки Paper, предложенные сообществом улучшения и устойчивость сохранения данных.

В прежних экспериментальных сборках расчёты сна ускорились примерно в пять раз, обнаружение железных големов − примерно в четыре раза. В отдельных игровых наблюдениях минимальный FPS клиента вырос почти вдвое. Это исторические результаты отдельных стендов, а не гарантия прироста на любом сервере.

![Историческое сравнение RZMC и Purpur](docs/assets/historical-benchmark.jpg)

При испытании с примерно 1000 мобов 31 декабря 2026 года среднее время тика (MSPT) снизилось на 16,7%, p99 − на 29,1%, максимальный тик − более чем вдвое. В измеренной серии RZMC не было тиков дольше 50 мс. Потребление памяти оставалось сопоставимым; не все метрики сборщика мусора улучшились. Эти замеры не являются результатами текущей сборки.

### Версионирование

- `v26.3` соответствует версии Minecraft, а `vX.XX` − версии RZMC.
- `v0.00` − исходная база Purpur. Самостоятельное изменение ядра или группа связанных правок увеличивает номер RZMC на 0.01.
- Исправления уже внесённых изменений (BugFixes), документация и инфраструктурные коммиты номер ядра не повышают.
- Pre-release − предварительная сборка; повторная сборка той же версии не повышает её номер.

Изменения ядра перечислены в [changelog.md](changelog.md).

### RZMC Playit

Ветка `v26.3-playit_gg` добавляет в ядро Java-интеграцию с [Playit.gg](https://playit.gg/). Это отдельная версия RZMC с сетевым транспортом для Minecraft Java TCP. Основное ядро без этого транспорта находится в [v26.3](https://github.com/ruvezove/rzmc-project/tree/v26.3).

- Транспорт Playit на Java 25 с Netty, встроенный в серверное ядро.
- Отдельный Bukkit-плагин для управления состоянием агента и контроллера.
- Состояния туннеля, подключения и регистрации разделены; предусмотрены автоматическое переподключение и ограниченное ожидание завершения сетевых задач.
- Интеграция касается сетевого транспорта, а проверка личности игроков остаётся задачей Minecraft и системы авторизации сервера. Перед публичным использованием необходимо проверить фактическую защиту доступа.

### Стабильность соединения

По результатам ручного игрового наблюдения владельца проекта, при подключении через удалённый узел Playit в Мумбаи (Индия) игровой пинг оставался в диапазоне **485–492 мс**. Разброс составил всего 7 мс; соединение работало устойчиво даже при большой задержке. Это наблюдение конкретного маршрута, а не гарантия низкого пинга или стабильности на всех узлах.

### Статус

Playit развивается в отдельной ветке. Совместимость плагина и ядра определяется конкретной сборкой. Исторические показатели производительности обычного RZMC не являются отдельным бенчмарком Playit.

### Контакты и лицензии

- Telegram: [@ruvezoveofficial](https://t.me/ruvezoveofficial)
- Telegram-канал: [RZMC Optimized Core](https://t.me/rzmcoptimizedcore)

RZMC основан на работе [Purpur](https://github.com/PurpurMC/Purpur), [Paper](https://github.com/PaperMC/Paper) и [Paperweight](https://github.com/PaperMC/paperweight). Сохраняются авторство и лицензии исходных проектов. Патчи распространяются по MIT, если не указано иное; см. [LICENSE](LICENSE).

Интеграция включает MIT-лицензированный [Playit Companion](https://github.com/playit-cloud/playit-companion); [текст лицензии](purpur-server/src/main/resources/META-INF/licenses/playit-companion-LICENSE.txt).

---

<a id="en"></a>

## English

RZMC (Ruve Zove Mine Core) is an independent [Purpur](https://github.com/PurpurMC/Purpur) fork for Minecraft Java Edition 26.3 servers. It focuses on performance, stability and fair gameplay while aiming to retain compatibility with the Paper and Bukkit ecosystem.

### Performance and stability

We investigate unnecessary server overhead and improve entity processing, fluids, sleeping, equipment, inventories, plants and world generation. Our work also covers reported Paper bugs, community proposals and data persistence.

In earlier experimental builds, sleep calculations ran approximately five times faster and iron golem detection approximately four times faster. In some gameplay observations, minimum client FPS nearly doubled. These are historical observations from specific test configurations, not guaranteed improvements for every server.

The historical comparison image above summarizes a test with approximately 1,000 mobs on December 31, 2026. Average milliseconds per tick (MSPT) fell by 16.7%, p99 by 29.1%, and the maximum tick duration by more than half. No RZMC tick exceeded 50 ms in the measured series. Memory use was comparable; not every garbage collection metric improved. These results do not benchmark the current build.

### Versioning

- `v26.3` identifies the Minecraft version, while `vX.XX` identifies the RZMC version.
- `v0.00` is the original Purpur baseline. A self-contained core change or related group of changes increases the RZMC version by 0.01.
- Bug fixes to previously introduced changes, documentation and infrastructure commits do not increase the core version.
- A pre-release is a preliminary build. Rebuilding the same version does not increment its number.

Core changes are recorded in [changelog.md](changelog.md).

### RZMC Playit

The `v26.3-playit_gg` branch adds Java integration with [Playit.gg](https://playit.gg/) to the core. This separate RZMC edition includes a network transport for Minecraft Java TCP. The standalone core without this transport is maintained in [v26.3](https://github.com/ruvezove/rzmc-project/tree/v26.3).

- Java 25 Playit transport integrated into the server core using Netty.
- A separate Bukkit plugin for agent and controller management.
- Independent tunnel, connection and enrollment statuses, automatic reconnection, and bounded waiting during network shutdown.
- The integration handles network transport; player identity verification remains the responsibility of Minecraft and the server's authentication system. Verify effective access protection before public use.

### Connection stability

In a manual gameplay observation reported by the project owner, the connection through a distant Playit node in Mumbai, India, maintained an in-game latency of **485–492 ms**. The range was only 7 ms, and the connection remained stable despite substantial latency. This is an observation of a specific route, not a guarantee of low latency or stability across all nodes.

### Status

Playit is maintained in a separate branch. Plugin and core compatibility depends on the specific build. The historical standalone RZMC performance figures are not a dedicated Playit benchmark.

### Contact and licenses

- Telegram: [@ruvezoveofficial](https://t.me/ruvezoveofficial)
- Telegram channel: [RZMC Optimized Core](https://t.me/rzmcoptimizedcore)

RZMC builds on [Purpur](https://github.com/PurpurMC/Purpur), [Paper](https://github.com/PaperMC/Paper) and [Paperweight](https://github.com/PaperMC/paperweight). Upstream attribution and licenses are preserved. Patches are MIT-licensed unless otherwise stated; see [LICENSE](LICENSE).

The integration includes the MIT-licensed [Playit Companion](https://github.com/playit-cloud/playit-companion); see its [license](purpur-server/src/main/resources/META-INF/licenses/playit-companion-LICENSE.txt).
