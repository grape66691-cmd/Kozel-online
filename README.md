# Козёл онлайн — сервер

Сервер для нативного Android-приложения «Козёл». Сейчас это заготовка:
она проверяет, что Render собирает и запускает проект. Игровая логика
(комнаты, лобби, ходы, режимы) будет добавлена следующими коммитами.

## Деплой на Render

1. Войди в Render и нажми **New → Web Service**.
2. Выбери **Public Git Repository** и вставь:
   `https://github.com/grape66691-cmd/Kozel-online`
3. Name: уникальный, например `kozel-online-grape66691`
   (имя `kozel-online` уже занято другим приложением на Render).
4. Runtime должен определиться как **Docker** (есть `Dockerfile`).
5. Instance Type: **Free**.
6. Deploy Web Service.

После сборки Render выдаст свой адрес вида
`https://kozel-online-grape66691.onrender.com` — точный адрес смотри
в блоке **Service Address** на странице сервиса.
Открой его в браузере: должен прийти JSON `{"ok":true,...}`.

Free-сервис засыпает после 15 минут без запросов и просыпается примерно
за минуту.
