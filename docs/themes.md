# Настройка тем

Пользователь выбирает тему в «Настройки → Приложение → Тема оформления». В поставке есть «Классическая», «Стекло», «Видеотека», «Неон» и «Зимние огни». Выбор сохраняется при переключении между ТВ и мобильным интерфейсом. Оба читают общую палитру из ядра. Конфигурации входят в APK; после изменения ресурсов нужно пересобрать приложение.

## Добавить тему

Добавить палитру в `core/src/main/res/values/theme_palettes.xml`. Стиль может наследовать готовую палитру.

```xml
<style name="SeasonvarInterfacePalette.Night" parent="SeasonvarInterfacePalette.Classic">
    <item name="seasonvarAccentColor">#FF80CBC4</item>
    <item name="seasonvarOnAccentColor">#FF102020</item>
    <item name="seasonvarSurfaceColor">#66102020</item>
    <item name="seasonvarDialogBackgroundColor">#FF102020</item>
</style>
```

Добавить название в `core/src/main/res/values/interface_strings.xml` и зарегистрировать палитру в `core/src/main/res/xml/interface_themes.xml`.

```xml
<theme id="night" label="@string/interface_theme_night" style="@style/SeasonvarInterfacePalette.Night" />
```

Идентификатор хранится в настройках и сохраняется при переименовании темы. Он начинается с латинской строчной буквы, содержит строчные буквы, цифры и подчёркивания, длина до 64 символов. Значение `blurred_poster` зарезервировано для восстановления старой настройки. Атрибут `defaultTheme` задаёт выбор при отсутствии подходящего сохранённого значения.

Для особых параметров на ТВ добавить стиль в `ui-tv/src/main/res/values/theme_night.xml`.

```xml
<style name="SeasonvarInterfaceTheme.Night" parent="SeasonvarInterfaceTheme.Classic">
    <item name="seasonvarPosterBackgroundEnabled">true</item>
    <item name="seasonvarPosterBlurRadius">3</item>
    <item name="seasonvarPosterDimPercent">65</item>
    <item name="seasonvarFocusedTextColor">#FF102020</item>
    <item name="seasonvarFocusedOutlineTextColor">#FF80CBC4</item>
    <item name="seasonvarFocusedTextFontWeight">700</item>
</style>
```

Связать оформление с общим идентификатором в `ui-tv/src/main/res/xml/tv_interface_themes.xml`. Без записи ТВ применяет общую палитру и стандартные параметры оформления.

```xml
<theme id="night" style="@style/SeasonvarInterfaceTheme.Night" />
```

Оба интерфейса подхватывают ресурсы без изменений Kotlin. Размытие в теме «Стекло», фон с ёлкой и гирлянда в теме «Зимние огни» относятся к оформлению ТВ.

## Где находятся параметры

| Файл | Назначение |
| --- | --- |
| `core/src/main/res/xml/interface_themes.xml` | Общий реестр, порядок выбора и тема по умолчанию |
| `core/src/main/res/values/theme_palettes.xml` | Общие цвета пяти тем |
| `core/src/main/res/values/theme_palette_attributes.xml` | Атрибуты общей палитры |
| `ui-tv/src/main/res/xml/tv_interface_themes.xml` | Связь общих тем с оформлением ТВ |
| `ui-tv/src/main/res/values/theme_*.xml` | Параметры ТВ, в том числе фокус, фон и стиль плеера |
| `ui-tv/src/main/res/values/themes.xml` | Размеры и тема Android-окна ТВ |

## Группы атрибутов

Все имена начинаются с `seasonvar`; точные имена и типы перечислены в `theme_attributes.xml`.

- Палитра: акцент и текст на нём, основной и второстепенный текст, поверхности, фон страницы, подложка диалога, цвета успеха, ошибки и проверки.
- Текст в фокусе: `FocusedTextColor` — на залитой кнопке, `FocusedOutlineTextColor` — на фоне без заливки. Первый по умолчанию использует `OnAccentColor`, второй при отсутствии значения сохраняет цвет элемента. `FocusedTextFontWeight`: 0 сохраняет исходное начертание, 400 — обычное, 700 — жирное; допустимы значения 1–1000. Во встроенных темах сохранено значение 0. Правила общие для кнопок, меню, строк настроек и выбора, карточек, актёров и списка рецензий. Размеры текста, шрифты и стиль читаемого текста рецензии не меняются.
- Рамки: `TextButtonOutline`, `MenuButtonOutline`, `IconButtonOutline`, `CardOutline`, `SurfaceOutlineColor`, `SurfaceOutlineWidth`, `FocusBorderWidth`. В «Стекле» рамки иконок и бокового меню выключены. Если `MenuButtonOutline` не задан, меню использует `TextButtonOutline`.
- Украшения: `AnimatedSideGarland` включает гирлянду у левого края всех экранов с боковым меню. Размытый провод уходит за боковое меню и выходит из-за него петлёй. Мягкое мерцание видно у края меню и на ёлке.
- Свечение фокуса: `FocusGlowRadius` задаёт радиус мягкого ореола вокруг выделенной кнопки или карточки. Нулевое или отсутствующее значение выключает эффект. `FocusGlowColor` задаёт цвет с прозрачностью.
- Скругления: `ButtonCornerRadius`, `CardCornerRadius`.
- Большой постер над лентой: `PreviewPosterAspectPercent` задаёт ширину области относительно её высоты (по умолчанию 75, область 3:4), `PreviewPosterMaxWidthPercent` ограничивает долю ширины блока (по умолчанию 50, диапазон 1–100). Изображение центрируется без увеличения маленького файла; крупное пропорционально уменьшается. Загрузка не меняет ширину описания — [ADR-0176](adr/0176-fixed-selected-poster-area.md).
- Интервалы: внешние поля страницы, `SpacingSmall/Medium/Large/ExtraLarge/Section`, промежутки и отступы меню, контента, карточек и меток, внутренний вертикальный отступ часов. Габариты кнопок, карточек, постеров, диалогов и фотографий остаются общими.
- Фон: `PosterBackgroundEnabled`, `PosterBlurRadius`, `PosterDimPercent`, `PosterEdgePercent`, `PosterFadeEdgePercent`, `PosterFadeMillis`, `PosterStaticImage`, `PosterFallbackImage`, `PosterFallbackScalePercent`. Если задан `PosterStaticImage`, выбранное изображение из ресурсов заполняет страницу и проходит через то же размытие и кеширование. Иначе источником служит уже загруженный постер выбранного сериала. В списках и карточках до его готовности, при ошибке или пустом результате остаётся цвет страницы, к которому затухают градиенты. На экранах без сериалов `PosterFallbackImage` задаёт локальный drawable: в «Стекле» это `@drawable/ic_launcher`. Он использует те же размытие, затемнение и ограниченный кеш, без сетевых запросов. `PosterFallbackScalePercent` (1–100, по умолчанию 100) уменьшает запасное изображение относительно заполнения экрана и центрирует его; в «Стекле» значение 33. Масштаб постеров остаётся прежним. Радиус относится к уменьшенному изображению, а не к пикселям экрана; поддерживаются значения от 0 до 256. Затемнение и края задаются в процентах, ширина затухания края — от 0 до 50%.
- Анимации: `PosterFadeMillis` допускает 0 для мгновенного показа; `RefreshRotationMillis` задаёт положительную длительность оборота индикатора. Отдельных размытий под кнопками нет.
- Плеер: необязательный `PlayerStyle` ссылается на стиль для экрана просмотра. Он может наследовать тему приложения и менять палитру меню и заголовков. `PlayerBackgroundColor`, `PlayerClockBackgroundColor`, `PlayerControlsColor`, `PlayerPlayedColor`, `PlayerBufferedColor`, `PlayerUnplayedColor`. Размеры, шрифты, шаг перемотки и поведение плеера остаются общими.

Цвета допускают альфа-канал `#AARRGGBB`. Фон страницы, видеофон и акцент должны быть непрозрачными. Толщина рамки фокуса положительна; отступы и скругления неотрицательны. Для диалогов предпочтительна непрозрачная подложка: иначе через текст может просвечивать содержимое нижнего экрана. Размеры текста и семейства шрифтов темой не меняются.

## Проверить изменение

```bash
make check
make theme-config-probe DEVICE=emulator-5554
make button-layout-probe DEVICE=emulator-5554 PROBE_THEME=night
make ui-screens-probe DEVICE=emulator-5554 PROBE_THEME=night
make run-profile DEVICE=emulator-5554
```

`theme-config-probe` проверяет все зарегистрированные стили, сохранение выбора, отключение фона, геометрию и фокус. Дополнительная debug-фикстура проверяет нестандартные значения параметров и передачу цветов нативным элементам Media3. Она отсутствует в пользовательском реестре и в profile/release APK.

Снимки проб необходимо просмотреть: автоматическая проверка не оценивает контраст и удачность сочетания цветов. Проверить пультом диалоги, длинные названия, оба вида списка, возврат из карточки и перезапуск. После изменения оформления плеера запустить реальное видео по инструкции `make player-probe` в [development.md](development.md), просмотреть кадры, паузу, перемотку и переходы.

Производительность сравнивать на одном profile APK и одном устройстве командами `make profile-list` и `make profile-details`; идентификатор темы передаётся через `LIST_APPEARANCE` или `DETAILS_APPEARANCE`. Результаты эмулятора не заменяют замеры на приставке.
