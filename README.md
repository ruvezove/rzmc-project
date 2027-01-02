<p align="center">
  <img src="docs/assets/rzmc-banner.jpg" alt="RZMC Minecraft server core" width="100%">
</p>

# RZMC | Minecraft 26.3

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

### Функции ядра

- Оптимизации производительности и исправления игровых механик, API и генерации мира.
- Нативные средства честной игры; список принятых античитов ведётся в [anticheats.md](anticheats.md).
- Настройки RZMC в отдельном `rzmc.yml`, включая управление генерацией мира и высотой.

### Статус и сборки

Доступны предварительные сборки для Minecraft 26.3. [GitHub Releases](https://github.com/ruvezove/rzmc-project/releases) содержит JAR, контрольную сумму SHA-256 и журнал изменений. Перед заменой рабочего ядра рекомендуем проверку на тестовом сервере.

### Запуск и сборка из исходников

Требуется Java 25. Рекомендуемый профиль с Shenandoah:

```bash
java -Xms1G -Xmx3G -XX:+UseShenandoahGC -XX:MetaspaceSize=192m -XX:ActiveProcessorCount=8 -Dmax.bg.threads=4 -jar RZMC.jar nogui
```

Размер кучи и число потоков подбираются под оборудование и нагрузку. Используйте Java 25 с поддержкой Shenandoah, а `RZMC.jar` замените именем скачанного файла.

Для сборки обычного ядра:

```bash
./gradlew applyAllPatches
./gradlew createPaperclipJar
```

В Windows используйте `gradlew.bat`. Paperclip JAR находится в `purpur-server/build/libs`.

### Контакты и лицензии

- Telegram: [@ruvezoveofficial](https://t.me/ruvezoveofficial)
- Telegram-канал: [RZMC Optimized Core](https://t.me/rzmcoptimizedcore)

RZMC основан на работе [Purpur](https://github.com/PurpurMC/Purpur), [Paper](https://github.com/PaperMC/Paper) и [Paperweight](https://github.com/PaperMC/paperweight). Сохраняются авторство и лицензии исходных проектов. Патчи распространяются по MIT, если не указано иное; см. [LICENSE](LICENSE).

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

### Core features

- Performance optimizations and fixes for gameplay, APIs and world generation.
- Native fair-play features; see [anticheats.md](anticheats.md) for the accepted anti-cheats.
- Separate `rzmc.yml` configuration, including world generation and height controls.

### Status and builds

Pre-release builds for Minecraft 26.3 are available. [GitHub Releases](https://github.com/ruvezove/rzmc-project/releases) provides the JAR, SHA-256 checksum and changelog. Test on a staging server before replacing your production core.

### Running and building from source

Java 25 is required. Recommended Shenandoah profile:

```bash
java -Xms1G -Xmx3G -XX:+UseShenandoahGC -XX:MetaspaceSize=192m -XX:ActiveProcessorCount=8 -Dmax.bg.threads=4 -jar RZMC.jar nogui
```

Adjust heap size and thread counts for your hardware and workload. Use a Java 25 distribution with Shenandoah support and replace `RZMC.jar` with the downloaded file name.

To build the standalone core:

```bash
./gradlew applyAllPatches
./gradlew createPaperclipJar
```

On Windows, use `gradlew.bat`. The Paperclip JAR is located in `purpur-server/build/libs`.

### Contact and licenses

- Telegram: [@ruvezoveofficial](https://t.me/ruvezoveofficial)
- Telegram channel: [RZMC Optimized Core](https://t.me/rzmcoptimizedcore)

RZMC builds on [Purpur](https://github.com/PurpurMC/Purpur), [Paper](https://github.com/PaperMC/Paper) and [Paperweight](https://github.com/PaperMC/paperweight). Upstream attribution and licenses are preserved. Patches are MIT-licensed unless otherwise stated; see [LICENSE](LICENSE).
