# Промпт для серии обложек Knowledge Hub

## Референс и параметры

Приложите изображения `topic_cover_all.webp`, `topic_cover_inbox.webp` и `topic_cover_ai.webp` из `app/src/main/res/drawable-nodpi/`. Для предметных тем добавьте `topic_cover_english.webp`, `topic_cover_construction.webp`, `topic_cover_humor.webp` или `topic_cover_hobbies.webp`. Используйте эти принятые обложки как эталон освещения, материалов и масштаба.

Подставьте в шаблон физический предмет, который легко узнать в небольшом размере, и максимум два сопровождающих предмета. Например, для «Английский язык» подойдёт открытое учебное пособие с наушниками, для «Строительство и ремонт» — шуруповёрт и рулетка.

## Промпт

> Create a single square topic cover for the Knowledge Hub Android app. Subject: **[a clearly recognizable physical object and at most two supporting objects]**. Match the attached accepted Knowledge Hub covers as a tightly art-directed series. A tactile, realistic 3D studio product photograph on a deep cobalt-to-navy seamless background and matching satin tabletop. Directional soft key light from the upper left, restrained blue rim light, grounded contact shadows, and only subtle tabletop reflections. Favor real brushed metal, matte plastic, paper, glass and fabric. Let natural colors or a small warm accent identify the subject. Use an eye-level or slightly elevated three-quarter camera angle. Form one centered, readable silhouette with headroom and breathing space on both sides. Place the visual center slightly above the geometric center. Keep the lower fifth quiet for an app-rendered caption and reserve the top-right corner for a selection mark. Make this a crisp, believable object study with modest contrast in the background. No visible words or characters, no branding, no grid, no frames, no rounded corners, no glowing trails or particles, no added caption plate, no heavy bottom vignette, no people. Edge-to-edge square art, opaque, 1:1.

Для серии из восьми замените первое и последнее предложения на следующую инструкцию и перечислите восемь сюжетов в порядке чтения.

> Create an outer image in a 2:1 aspect ratio consisting of exactly four columns and two rows of equal square illustrations, edge to edge, with zero gutters, separators or outer margins. Each tile stands alone as an independent square studio scene. Apply the same camera height, scale, background and light direction to all eight. Here are the subjects in left-to-right, top-to-bottom order: **[1–8]**.

## Подготовка файла

1. Экспортируйте отдельные квадратные изображения в WebP размером 384 × 384 px. Для сетки обрежьте внешние 2 px каждой ячейки перед масштабированием, чтобы в файл не попала соседняя сцена.
2. Используйте имя `topic_cover_<тема_латиницей>.webp`. Android рисует название, скругление и признак выбора поверх исходного изображения.
3. Просмотрите обложку в масштабе 96–120 dp, включая двухстрочное название. Сверьте освещение с референсом и наличие отличимого силуэта, затем добавьте новый пресет в `TopicCovers.kt`, если это требуется для темы.
