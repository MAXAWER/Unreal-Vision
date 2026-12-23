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

## Что приложение видит и слышит

Ничего из этого не покидает телефон: своего сервера у приложения нет, рекламы и сбора статистики тоже.

- **Камера** — только если включить «Наклоны головы», и только пока идёт работа в очках. Снимки передней
  камеры разбираются в памяти на самом телефоне (где лицо и как далеко) и сразу забываются.
- **Микрофон** — только если включить голос, и только пока вы удерживаете кнопку или нажали её. Речь
  распознаёт служба самого телефона.
- **Уведомления** — только если включить их показ на очках. Показываются на несколько секунд и нигде не хранятся.
- **Мышь и геймпад** во время работы читает служебный процесс напрямую, чтобы они управляли очками; по
  окончании они снова принадлежат Android. **Кнопка блокировки** во время работы гасит только экран телефона;
  долгое нажатие и экстренный вызов остаются как есть.
- **Рабочий стол**: какие приложения открыты и где стоят окна, а также уменьшенные картинки последних окон
  хранятся в закрытой памяти приложения, чтобы вернуть всё после перезапуска. Удаляются вместе с окном.

Unreal Vision starts a shell-level helper through the phone's own wireless debugging or local
adb port. Report vulnerabilities privately via the repository's Security tab.

Nothing the app sees or hears leaves the phone: there is no server, no ads, no analytics. The camera (following
the head from the desk), the microphone (voice) and the notifications (shown on the glasses) are off until you
switch them on, are used only while a session runs, and nothing of them is stored. Small pictures of the last
windows are kept in the app's private storage to bring the desktop back, and go when a window is closed.
