# ADR-0230. Фоновая иллюстрация для параллакса «Неон»

Принято 2026-12-05.

## Решение

Для телевизора и телефона используем общий ресурс [neon_city.webp](../../core/src/main/res/drawable-nodpi/neon_city.webp). Крупные архитектурные планы, голубая эстакада, неоновые вывески и отражения на мокрых крышах остаются узнаваемыми при небольших смещениях и портретном кадрировании. Одна иллюстрация сохраняет непрерывный фон при переходе между карточками. Правила движения описаны в [ADR-0229](0229-neon-city-parallax.md).

## Финальная генерация

Встроенный ImageGen, редактирование исходной панорамы `core/src/main/res/drawable-nodpi/neon_city.webp` из коммита `e4d0bcfb121518a15f3008906065b41a0cb650f4`, один непрозрачный кадр (`transparent_background=false`). Запрошен горизонтальный формат 16:9. Полученный PNG размером 1672 × 941 перекодирован в WebP командой `cwebp -q 83` с сохранением размеров. Модель и seed инструмент не сообщил.

```text
Revise this wide 16:9 midnight city painting for a cyberpunk game menu. Keep the iconic diagonal cyan skytrain, inky blue skyline, deep layers and large dark architectural shapes. Make it feel inhabited by neon: add a handful of unmistakable projecting shop signs, stacked vertical tubes, a magenta abstract koi outline, a half-lit round cyan sign under an awning, varied heights and scales. Give the middle portrait crop its own distinctive modest sign. Rain slants through the light of a street lamp; wet concrete balconies, glazed facades and the street far below catch broken elongated cyan, raspberry and occasional amber reflections. Gentle halation and atmospheric optical defocus in the distance; the rain is part of the landscape, no screen-wide particle overlay. Cinematic restrained exposure; central dark surfaces for legible white interface text. Landscape only, no readable words, logos, people or UI.
```
