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

Своего сервера у приложения нет, рекламы и сбора статистики тоже. Само оно ничего из этого никуда не отправляет.

- **Камера** — только если включить «Наклоны головы», и только пока идёт работа в очках. Снимки передней
  камеры разбираются в памяти на самом телефоне (где лицо и как далеко) и сразу забываются.
- **Микрофон** — только если включить голос, и только когда вы попросите: клавишей, кнопкой или наклоном головы
  к плечу. Речь распознаёт служба телефона: на нём самом, если в нём есть русский язык, иначе через его обычное
  распознавание, а оно может отправлять звук в интернет, например в Google.
- **Уведомления** — только если включить их показ на очках. Показываются на несколько секунд и нигде не хранятся.
- **Клавиатура** подключённая: сочетания клавиш ловит служба специальных возможностей, которую приложение включает
  само, когда она нужна. Клавиши доступны ей, только пока вы в очках; содержимое экрана она не читает.
- **Мышь и геймпад** во время работы читает служебный процесс напрямую, чтобы они управляли очками; по
  окончании они снова принадлежат Android. **Кнопка блокировки** во время работы гасит только экран телефона;
  долгое нажатие и экстренный вызов остаются как есть.
- **Рабочий стол**: какие приложения открыты и где стоят окна, а также уменьшенные картинки последних окон
  хранятся в закрытой памяти приложения, чтобы вернуть всё после перезапуска. Удаляются вместе с окном.

Unreal Vision starts a shell-level helper through the phone's own wireless debugging or local
adb port. Report vulnerabilities privately via the repository's Security tab.

There is no server, no ads, no analytics, and the app itself sends nothing it sees or hears anywhere. Speech is
recognised by the phone's own service: on the phone where Russian is installed for that, otherwise by its usual
recogniser, which may send the sound to the internet, for example to Google. The camera (following
the head from the desk), the microphone (voice) and the notifications (shown on the glasses) are off until you
switch them on, are used only while a session runs, and nothing of them is stored. Small pictures of the last
windows are kept in the app's private storage to bring the desktop back, and go when a window is closed. The
shortcuts of an attached keyboard are caught by the app's own accessibility service, which it switches on when it
is needed; keys reach it only while a session runs, and it does not read what is on the screen.
