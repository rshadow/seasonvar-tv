# ADR-0230. Фоновая иллюстрация для параллакса «Неон»

Принято 2026-12-05.

## Решение

Для телевизора и телефона используем общий ресурс [neon_city.webp](../../core/src/main/res/drawable-nodpi/neon_city.webp). Голубая дуга и малиновые линии пересекаются на почти чёрном фоне. Разная резкость и отражения создают глубину в широком и портретном кадре. Движение фона описано в [ADR-0229](0229-neon-city-parallax.md).

## Финальная генерация

ImageGen отредактировал один референс — абстрактную композицию с мягкими голубой и малиновой дугами. Параметр `transparent_background=false`, запрошенный формат 16:9. Полученный кадр 1672 × 941 сохранён в WebP без изменения размеров командой `cwebp -q 90`.

```text
Edit the reference abstract wallpaper into a striking optical neon light sculpture seen in extreme close-up. Wide landscape 16:9. Preserve its asymmetric overlapping sweeping curves and portrait crop, but carve much deeper near-black petrol negative space between them. Replace the muted gradient edges with sparse hot electric cyan and saturated raspberry-pink luminous filaments, tiny near-white cores only in short sections, rich colored bloom falling off into ink, as if light travels through bent clear glass. One cyan sweep cuts down from upper left and recedes at mid-frame; two slender magenta echoes drift upward from bottom right, on separate depth planes. Selective optical defocus behind the crisp front edge, tactile diffusion and faint reflections, immersive, dimensional, premium. Keep most pixels dark and quiet for a TV menu; avoid flat colored sheets, busy line patterns, imagery, lettering, objects, symbols or UI.
```
