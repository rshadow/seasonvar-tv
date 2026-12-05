# ADR-0230. Фоновая иллюстрация для параллакса «Неон»

Принято 2026-12-05.

## Решение

Для телевизора и телефона используем общий ресурс [neon_city.webp](../../core/src/main/res/drawable-nodpi/neon_city.webp). Крупные архитектурные планы, голубая линия и малиновые окна остаются узнаваемыми при небольших смещениях и портретном кадрировании. Одна иллюстрация сохраняет непрерывный фон при переходе между карточками. Правила движения описаны в [ADR-0229](0229-neon-city-parallax.md).

## Финальная генерация

Встроенный ImageGen, генерация по тексту без референса, один непрозрачный кадр (`transparent_background=false`). Запрошен горизонтальный формат 16:9. Полученный PNG размером 1672 × 941 перекодирован в WebP командой `cwebp -q 83` с сохранением размеров. Модель и seed инструмент не сообщил.

```text
Wide 16:9 cinematic abstract cyberpunk city at midnight, a still atmospheric game menu background. Deep ink navy architectural planes recede in several layers, one long muted cyan luminous transit line crosses the middle distance diagonally, a handful of raspberry windows at varying heights on the opposite side. Atmospheric perspective, soft gentle optical defocus baked into the image, identifiable broad shapes, subtle haze, tactile cinematic lighting. Restrained low luminance throughout, moody dark center, interesting shapes through the center crop for portrait framing. Edge to edge city, no people, no text, no legible signs, no logos, no interface, no borders.
```
