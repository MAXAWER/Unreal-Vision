# Безопасность / Security

Unreal Vision запускает собственный служебный процесс с правами shell (как `adb shell`) через
отладку по Wi‑Fi или локальный порт adb самого телефона. Поэтому:

- Устанавливайте APK только отсюда (папка `dist/` или собственная сборка). Публичные сборки
  подписаны общедоступным отладочным ключом — для распространения подписывайте своим ключом
  (переменные `UV_KEYSTORE`, `UV_KEYSTORE_PASSWORD`, `UV_KEY_ALIAS`, `UV_KEY_PASSWORD`).
- Если на телефоне неожиданно появится запрос «Разрешить отладку?», который вы не вызывали, —
  откажите.
- Уязвимости сообщайте приватно: на странице репозитория «Security» → «Report a vulnerability»,
  а не в открытых Issues.

Unreal Vision starts a shell-level helper through the phone's own wireless debugging or local
adb port. Report vulnerabilities privately via the repository's Security tab.
