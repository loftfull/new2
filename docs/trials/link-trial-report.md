# Испытание маршрутизации ссылок

Тридцать живых ссылок Instagram и YouTube пропущены через правила
приложения. Правила подняты из production-исходников, скомпилированы
и выполнены - в отчёте то, что делает приложение, а не его описание.

**Итог: 30 из 30 ссылок прошли все проверки.**

| | |
|---|---|
| Ссылок | 30 (15 Instagram, 15 YouTube) |
| Проверок на ссылку | 6 |
| Правила приложения | выполнены |
| Тест на Kotlin | собран и прошёл |

## Что проверялось

1. **Маршрутизация.** Приложение опознаёт источник, публикацию и адрес,
   по которому пойдёт загрузка. Правила взяты из `LibraryStore.kt`,
   `PublicVideo.kt` и `XPublication.kt` без единого изменения.
2. **Публичность.** Страница публикации отвечает и показывает материал,
   а не стену входа.
3. **Ожидаемое медиа.** Число слайдов и вид публикации совпадают с тем,
   что приложение собирается скачать.
4. **Запасной путь.** Название и обложка, которые приложение берёт,
   когда видео скачать не удалось, на месте.

## Результат по ссылкам

| Ссылка | Вид | Источник | Публикация | Проверок | Итог |
|---|---|---|---|---|---|
| `https://www.instagram.com/p/CUbHfhpswxt/` | публикация, обычная ссылка | Instagram | Everyday Astronaut | 6 | пройдено |
| `https://www.instagram.com/p/DgqSvVqn29N` | публикация без завершающего слэша | Instagram | NASA | 6 | пройдено |
| `https://www.instagram.com/p/DhGd-I6Dw11/` | публикация, обычная ссылка | Instagram | NASA | 6 | пройдено |
| `https://www.instagram.com/p/DhDfBOmjwUS/` | публикация, обычная ссылка | Instagram | NASA | 6 | пройдено |
| `https://www.instagram.com/p/Df8Tj7uNwUe/` | публикация, под которой лежит ролик | Instagram | Nike | 6 | пройдено |
| `https://www.instagram.com/p/Df4ywsum3SV/` | публикация, обычная ссылка | Instagram | Nike | 6 | пройдено |
| `https://www.instagram.com/reel/DeTUk4sDSp-/` | ролик | Instagram | NASA | 6 | пройдено |
| `https://www.instagram.com/reel/DcBx_I1iHZW/` | ролик | Instagram | NASA | 6 | пройдено |
| `https://www.instagram.com/reel/DdcI4o0Prsz/` | ролик | Instagram | Instagram | 6 | пройдено |
| `https://instagram.com/p/Dg745GERLp5` | публикация без www | Instagram | Google | 6 | пройдено |
| `https://m.instagram.com/p/DhBKaFJpZRz/` | мобильный хост | Instagram | NASA | 6 | пройдено |
| `https://www.instagram.com/p/DgqSvVqn29N/?utm_source=ig_web_copy_link` | публикация со служебной меткой | Instagram | NASA | 6 | пройдено |
| `https://www.instagram.com/reels/Dg745GERLp5` | адрес раздела reels | Instagram | Google | 6 | пройдено |
| `https://www.instagram.com/p/Dg0iHhQK_Q9/` | публикация, под которой лежит ролик | Instagram | NASA | 6 | пройдено |
| `https://www.instagram.com/p/Dgxk4mokeIg/` | публикация, обычная ссылка | Instagram | NASA | 6 | пройдено |
| `https://www.youtube.com/watch?v=dQw4w9WgXcQ` | обычная ссылка | YouTube | Rick Astley | 6 | пройдено |
| `https://youtu.be/dQw4w9WgXcQ` | короткая ссылка | YouTube | Rick Astley | 6 | пройдено |
| `https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s` | ссылка с местом во времени | YouTube | Rick Astley | 6 | пройдено |
| `https://m.youtube.com/watch?v=dQw4w9WgXcQ` | мобильный хост | YouTube | Rick Astley | 6 | пройдено |
| `https://www.youtube.com/embed/dQw4w9WgXcQ` | адрес встраивания | YouTube | Rick Astley | 6 | пройдено |
| `https://www.youtube.com/watch?v=jNQXAC9IVRw` | обычная ссылка | YouTube | jawed | 6 | пройдено |
| `https://youtu.be/jNQXAC9IVRw` | короткая ссылка | YouTube | jawed | 6 | пройдено |
| `https://www.youtube.com/watch?v=jNQXAC9IVRw&list=PLbpi6ZahtOH6Blw3RGYpWkSByi_T7Rygb` | ссылка с плейлистом | YouTube | jawed | 6 | пройдено |
| `https://www.youtube.com/shorts/aqz-KE-bpKQ` | короткое видео | YouTube | Blender | 6 | пройдено |
| `https://www.youtube.com/watch?v=aqz-KE-bpKQ` | обычная ссылка | YouTube | Blender | 6 | пройдено |
| `https://youtu.be/aqz-KE-bpKQ` | короткая ссылка | YouTube | Blender | 6 | пройдено |
| `https://www.youtube-nocookie.com/embed/kJQP7kiw5Fk` | адрес встраивания без cookie | YouTube | LuisFonsiVEVO | 6 | пройдено |
| `https://www.youtube.com/live/kJQP7kiw5Fk` | адрес прямого эфира | YouTube | LuisFonsiVEVO | 6 | пройдено |
| `https://www.youtube.com/watch?v=kJQP7kiw5Fk` | обычная ссылка | YouTube | LuisFonsiVEVO | 6 | пройдено |
| `https://www.youtube.com/shorts/kJQP7kiw5Fk` | короткое видео | YouTube | LuisFonsiVEVO | 6 | пройдено |

## Наблюдения

### Встраивание Instagram отвечает отказом

Адреса, которые приложение пробует первыми для Instagram -
`/embed/` и `/embed/captioned/` - отвечают клиенту без cookie кодом
400. Проверено на публикациях `CUbHfhpswxt`, `DgqSvVqn29N`, `DeTUk4sDSp-`.

Значит, для Instagram путь через страницу публикации - единственный
рабочий, а разбор встраивания работает только там, где Instagram его
отдаёт. Само приложение к этому готово: при отказе встраивания
остаётся разбор страницы и запасной путь с видимой картинкой.

### Видео без cookie было чужим источником

Испытание нашло расхождение: адрес
`youtube-nocookie.com/embed/...` приложение опознавало как ролик
YouTube - идентификатор находился, и импорт шёл по пути YouTube, - но
источник материала оказывался `Internet`, потому что таблица доменов
знала только `youtube.com` и `youtu.be`. Материал попадал в каталог
под значком интернета и не попадал в фильтр YouTube.

Домен добавлен в `sourceName`, и теперь `youtube-nocookie.com` - это
YouTube, как и остальные адреса роликов.

### Ролик по адресу `/p/` - это ролик

Публикация `Df8Tj7uNwUe` и `Dg745GERLp5` открываются по адресу `/p/`,
а на странице видно, что это ролик. Приложение узнаёт об этом из
разбора страницы (`instagramKind`), а не из адреса, - и ждёт именно
видео. Адрес `/reel/` и адрес `/p/` с роликом внутри дают один и тот же
ожидаемый медиафайл.

### Адрес меняется, публикация нет

Три формы одной публикации Instagram - обычная, со служебной меткой и
на мобильном хосте - сводятся приложением к одному адресу. Короткая
ссылка YouTube и обычная - тоже. 13 из 30 ссылок корпуса
отличаются от своей публикации только формой адреса.

### Не пройдено

Ни одна ссылка не дала повода для замечания.
