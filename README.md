# Козёл онлайн — сервер

Сервер для нативного Android-приложения «Козёл». Сейчас это заготовка:
она проверяет, что Render собирает и запускает проект. Игровая логика
(комнаты, лобби, ходы, режимы) будет добавлена следующими коммитами.

## Деплой на Render

1. Войди в Render и нажми **New → Web Service**.
2. Выбери **Public Git Repository** и вставь:
   `https://github.com/grape66691-cmd/Kozel-online`
3. Name: `kozel-online`.
4. Runtime должен определиться как **Docker** (есть `Dockerfile`).
5. Instance Type: **Free**.
6. Deploy Web Service.

После сборки Render выдаст адрес вида
`https://kozel-online.onrender.com`. Открой его в браузере: должен прийти
JSON `{"ok":true,...}`.

Free-сервис засыпает после 15 минут без запросов и просыпается примерно
за минуту.
