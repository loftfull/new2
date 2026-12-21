# Chat Composer в Knowledge Hub

В Android чат открывается через «AI → Открыть чат». Экран находится в `app/src/main/java/com/inspira/app/recovery/RecoveryChatComposer.kt`, тема и типографика — в `RecoveryTheme.kt`, графические ресурсы — в `app/src/main/res/drawable`. Чат использует существующие настройки модели и запросы к AI-провайдеру. `@` ищет материалы активной библиотеки. Через скрепку можно выбрать материал, UTF-8 файл TXT или Markdown либо фото для модели с поддержкой изображений. Одно вложение на запрос. Перед отправкой показываются провайдер и состав данных.

## Использование исходного TSX в отдельном веб-приложении

В репозитории есть служебная панель `mission-control` на Node.js со статическими страницами. Для неё отдельная интеграция React не настраивалась. Веб-версию чата можно создать в новом каталоге с шаблоном Next.js:

```sh
npx shadcn@latest init -t next
npm install lucide-react framer-motion
```

Шаблон устанавливает TypeScript и Tailwind CSS. Для готового Next.js-проекта без них установите зависимости и запустите настройку shadcn:

```sh
npm install tailwindcss @tailwindcss/postcss postcss
npm install -D typescript @types/node @types/react @types/react-dom
npx shadcn@latest init
npm install lucide-react framer-motion
```

Для Tailwind CSS 4 добавьте `@tailwindcss/postcss` в список плагинов `postcss.config.mjs` и `@import "tailwindcss";` в `app/globals.css`. При использовании каталога `src` файлы располагаются в `src/app`. Импортируйте глобальный CSS из корневого layout.

В `components.json` проверьте `tailwind.css`, `aliases.ui` и `aliases.utils`. Типовой путь UI — `components/ui`, либо `src/components/ui` при `@/*`, указывающем на `src/*`. Разместите исходный `chat-composer.tsx` в этом каталоге и демонстрацию в `app/chat/page.tsx`. Путь согласует импорт `@/components/ui/chat-composer` с размещением компонентов CLI. Если проект использует другой каталог, приведите `aliases.ui`, `tsconfig.json` и импорты к одному пути. Помощник `cn` доступен в `@/lib/utils` после настройки shadcn.

Исходный TSX использует встроенные хуки React, Framer Motion и иконки Lucide. Внешний провайдер контекста ему не требуется. В демонстрации есть статичные контакты и имитация ответа. При подключении реального сервиса замените генерацию по таймеру вызовом серверного API и передавайте реальные вложения, поскольку пример передаёт только имя и размер. Ключи провайдеров храните на сервере.

## Веб-пример выбора тегов

В Android выбор тегов находится в `app/src/main/java/com/inspira/app/recovery/TagPicker.kt` и использует тему `RecoveryTheme.kt`. Для отдельного веб-проекта настройте shadcn, TypeScript и Tailwind по шагам выше. Добавьте компоненты, которые импортирует демонстрация:

```sh
npx shadcn@latest add button input
npm install lucide-react
```

Пример импортирует хук из `@/components/hooks/use-tags`. Разместите `use-tags.tsx` по этому пути, а демонстрацию — в `components/ui/tags-demo.tsx`. Если хук тоже хранится в `components/ui`, замените его импорт на `@/components/ui/use-tags`. При конфигурации `@/*` → `src/*` добавьте префикс `src/` ко всем путям.
