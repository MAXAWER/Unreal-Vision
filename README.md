<div align="center">

<img src="docs/images/space-turned.webp" alt="Unreal Vision spatial desktop on Nreal Air / XREAL Air AR glasses: app windows stay in place while the head turns" width="860">

# Unreal Vision

**Пространственный компьютер из Android-смартфона и AR-очков Nreal Air / XREAL Air**

**A spatial computer out of an Android phone and Nreal Air / XREAL Air AR glasses**

[![Build](https://github.com/maxawer/unreal-vision/actions/workflows/build.yml/badge.svg?branch=claude/cool-knuth-f6zdde)](https://github.com/maxawer/unreal-vision/actions/workflows/build.yml)
[![APK 0.7.2](https://img.shields.io/badge/APK-0.7.2-2e8bff?logo=android&logoColor=white)](https://github.com/maxawer/unreal-vision/raw/claude/cool-knuth-f6zdde/dist/UnrealVision-0.7.2.apk)
[![Release](https://img.shields.io/github/v/release/maxawer/unreal-vision?color=2e8bff)](https://github.com/maxawer/unreal-vision/releases/latest)
![Android 11+](https://img.shields.io/badge/Android-11%2B-3ddc84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7f52ff?logo=kotlin&logoColor=white)
![No root](https://img.shields.io/badge/root-not%20needed-success)

[**⬇ Скачать APK 0.7.2 / Download APK**](https://github.com/maxawer/unreal-vision/raw/claude/cool-knuth-f6zdde/dist/UnrealVision-0.7.2.apk) ·
[Рабочий стол](#рабочий-стол) · [Управление](#управление) · [6DoF](#наклоны-головы-6dof) · [Установка](#установка) ·
[3D и VR](#объём-3d-и-vr) · [English](#english) · [История версий](CHANGELOG.md) · [Сайт](https://maxawer.github.io/Unreal-Vision/)

</div>

---

Подключите очки **Nreal Air / XREAL Air** (также Air 2, Air 2 Pro, Air 2 Ultra) к телефону — и вокруг вас
рабочий стол: до шести экранов и отдельные окна, которые стоят на своих местах, пока вы поворачиваете голову.
Мышь, клавиатура, геймпад, голова и голос работают одновременно, а телефон лежит погашенным в кармане.
Закончили — в следующий раз всё откроется там, где было.

Без root, без Shizuku и без компьютера: права, нужные для окон, приложение получает само через отладку
вашего же телефона.

**Unreal Vision** turns Nreal Air / XREAL Air glasses and an Android phone into a spatial desktop: up to six
screens and free windows that stay where you put them, a dock, snapping, a mouse, a keyboard, a gamepad, your
head and your voice, all at once, with the phone dark in your pocket, and everything back in its place the next
time. No root, no Shizuku, no PC. [More in English ↓](#english)

## Как это выглядит

<table>
<tr>
<td align="center"><img src="docs/images/space-screens.webp" width="420" alt="Three virtual monitors side by side in AR glasses, each with an app window"><br><sub>Три экрана</sub></td>
<td align="center"><img src="docs/images/space-desk.webp" width="420" alt="Two windows snapped to the halves of a virtual monitor, a third one over them"><br><sub>Окна на экране, как на компьютере</sub></td>
</tr>
<tr>
<td align="center"><img src="docs/images/space-home.webp" width="420" alt="App launcher on AR glasses: home view with app icons, clock and dock"><br><sub>Дом: все приложения</sub></td>
<td align="center"><img src="docs/images/space-controls.webp" width="420" alt="Control centre made of ground glass: follow or pin windows, size, brightness, volume"><br><sub>Пункт управления</sub></td>
</tr>
<tr>
<td align="center"><img src="docs/images/space-overview.webp" width="420" alt="Overview of all open windows in the spatial desktop"><br><sub>Все окна сразу</sub></td>
<td align="center"><img src="docs/images/space-choice.webp" width="420" alt="Choosing how many virtual monitors stand around you"><br><sub>Сколько экранов поставить</sub></td>
</tr>
</table>

<table>
<tr>
<td align="center"><img src="docs/images/phone-home.webp" width="200" alt="Unreal Vision main screen on the phone"><br><sub>Телефон</sub></td>
<td align="center"><img src="docs/images/phone-controller.webp" width="200" alt="Phone as a black touchpad for AR glasses"><br><sub>Пульт</sub></td>
<td align="center"><img src="docs/images/phone-settings.webp" width="200" alt="Settings as pictures instead of numbers"><br><sub>Настройки</sub></td>
<td align="center"><img src="docs/images/phone-setup.webp" width="200" alt="One-time setup without Shizuku"><br><sub>Первая настройка</sub></td>
</tr>
</table>

<sub>Это настоящий интерфейс приложения, снятый на компьютере без телефона; содержимое окон и иконки приложений условные.
Rendered from the app's real interface on a computer; window contents and app icons are made up.</sub>

> **Статус.** На ROG Phone 8 (Android 16) проверены запуск, вывод на очки и доступ прошлых версий.
> Новое в 0.7 покрыто тестами, но на телефоне и очках ещё не запускалось. Если что-то не так, в настройках есть
> журнал («Система» → «Доступ»): скопируйте его и пришлите в [Issues](https://github.com/maxawer/unreal-vision/issues).

## Рабочий стол

<img src="docs/images/space-windows.webp" alt="App windows side by side in AR glasses with a dock below" width="860">

- **Экраны.** Один, два, три, широкий, с боковыми, четыре — выбираются картинкой; можно добавлять свои, до шести,
  двигать за полоску, менять форму (16:9, 21:9, 32:9, книжный) и размер за уголок.
- **Окна** ставят на экран за заголовок: к краю — половина, к углу — четверть, к верху — весь экран. Границу между
  половинами можно тянуть. Окно без экрана стоит в воздухе само по себе, с полоской внизу; его можно закрепить в углу
  поля зрения, например навигатор или чат.
- **Как на компьютере**: приложение закрылось — окно ушло; ссылка из почты открылась в своём окне браузера;
  приложения, которые умеют только «книжно», получают высокое окно.
- **Док** внизу: дом, все окна, закреплённые и открытые приложения, время и заряд; большому окну он уступает место и
  выезжает, когда ведёте курсор за нижний край. **Дом** — приложения с поиском, экраны, открытые окна, окружения и
  настройки. **Обзор** показывает все окна сразу.
- **Всё на месте после перерыва.** Экраны, окна, их размеры и порядок запоминаются сами. Отключили очки, закрыли
  приложение или перезагрузили телефон — рабочий стол вернётся; приложения открываются по очереди, начиная с того,
  на что вы смотрите. Подключили очки — всё начинается само.
- **Уведомления** телефона по желанию ненадолго показываются на очках и открываются в окне своего приложения.
- **Окружения**: «Комната» прозрачна, вокруг остаётся настоящий мир; «Закат», «Сияние», «Ночь» и «Студия» закрывают его.
- **Стекло** — настоящее: за панелями всё размыто и преломляется у края; окна двигаются на пружинах и помнят скорость руки.

## Управление

Ничего переключать не нужно: чем двинули, то и ведёт курсор.

| Чем | Как |
|---|---|
| **Мышь** Bluetooth или USB | Как на компьютере: левая, правая и средняя кнопки, колесо; правая на заголовке — меню окна |
| **Клавиатура** | Печатает в окно, которым вы пользуетесь; Alt+Tab, Win+стрелки, Win+Tab и другие сочетания — список в настройках |
| **Геймпад** | Левый стик — курсор, правый — прокрутка, A — нажать, B — назад; подержать Start и Select вместе — отдать его игре |
| **Голова** | Когда нет мыши и геймпада, а телефон убран, курсор ведёт голова: кивок — нажать, покачать — назад; при ходьбе замирает |
| **Кнопки на очках** | Нажать и назад, когда под рукой ничего нет; иначе — яркость |
| **Голос** | «Открой YouTube», «домой», «закрой окно»; остальное печатается в поле. Включается в настройках |
| **Телефон** | Чёрный тачпад с тремя большими кнопками или указка по гироскопу |

**Кнопка блокировки** во время работы гасит только телефон: очки продолжают, касания в кармане не считаются, ещё одно
нажатие включает экран обратно. Долгое нажатие и экстренный вызов работают как обычно. Когда вы закончили, кнопка
снова обычная.

Жесты на тачпаде:

| Жест | Действие |
|---|---|
| Один палец / касание | Курсор / нажатие |
| Подержать палец | Зажать и тащить |
| Два пальца | Прокрутка; развести — масштаб |
| От края внутрь | Назад |
| Снизу вверх / и задержать | Домой / все окна |
| Три пальца вбок | Другое окно |
| Подержать три пальца | Погасить или включить телефон |

## Как держатся окна

Приложение читает гироскоп и акселерометр очков по USB и каждый кадр рисует картинку так, чтобы она оставалась на месте.

- **Идут за мной** (по умолчанию): шаги, тряска и дрожание головы сглаживаются, за поворотом окна мягко идут сами. Для видео на ходу.
- **Стоят на месте**: остаются там, где вы их поставили, пока не нажмёте «По центру». Для работы за столом.
- **Перед глазами**: картинка неподвижна относительно очков.

После подключения дайте очкам пару секунд побыть неподвижными. Поворот влево-вправо опереть не на что (компаса у очков
нет), поэтому за несколько минут закреплённые окна могут немного уйти — тогда «По центру».

## Наклоны головы (6DoF)

У Nreal Air нет камер, а гироскоп и акселерометр знают только поворот. Но кое-что можно:

- **Всегда**: приложение знает, что глаза поворачиваются вокруг шеи, и сдвигает близкое относительно дальнего. Окна
  перестают казаться наклейками на стекле.
- **Телефон на столе** («Наклоны головы» в настройках): поставьте телефон вертикально перед собой, и его передняя камера
  следит за вашим лицом. Наклонились ближе — окно ближе, заглянули сбоку — увидели сбоку. Снимки не сохраняются и никуда
  не отправляются. На ходу это отдыхает.

Настоящее хождение вокруг окон с этими очками невозможно без внешней камеры: только по акселерометру положение «уплывает»
за секунду.

## Объём, 3D и VR

- **Объём** переводит очки в 3D-режим (3840×1080, до 90 Гц): каждый глаз видит свою картинку, и окна стоят на
  настоящем расстоянии. Если двоится — «Дополнительно» → «Где сходятся картинки».
- **3D-видео** (две картинки рядом или одна над другой) в YouTube, браузере и любом плеере — в меню окна.
- **VR-плеер**: фильмы на киноэкране, видео 360° и VR180, файлы и ссылки.
- **Приложения чувствуют поворот головы** (опыт): окна получают гироскоп очков вместо телефонного.

## Установка

Нужны очки Nreal Air / XREAL Air и телефон с Android 11+, чей USB-C умеет выводить видео (DisplayPort Alt Mode).
Если разъёмов два, как у ROG Phone, видео может выводить только один из них; приложение подскажет.

1. Скачайте [**UnrealVision-0.7.2.apk**](https://github.com/maxawer/unreal-vision/raw/claude/cool-knuth-f6zdde/dist/UnrealVision-0.7.2.apk)
   и установите; новые версии ставятся поверх прежних. Свежие сборки есть и в артефактах GitHub Actions.
2. Откройте приложение и нажмите «Настроить». Три шага, каждый переключается сам: режим разработчика → отладка по Wi‑Fi →
   шесть цифр кода в уведомлении. Подойдёт любая сеть Wi‑Fi, даже без интернета.
3. Подключите очки. Если Android спросит, открывать ли Unreal Vision для этого устройства, — согласитесь.

### Что такое «доступ»

Чтобы открывать чужие приложения в окнах, вводить в них и гасить панель телефона, нужны права, которых у обычных
приложений нет. Unreal Vision подключается к отладке этого же телефона (как компьютер с `adb`, только изнутри) и
запускает собственный процесс с правами shell. Данные никуда не уходят.

- **После перезагрузки телефона** доступ включается сам, как только телефон окажется в любой сети Wi‑Fi. Обойти это без
  root нельзя: порт отладки при перезагрузке закрывается.
- **До перезагрузки** сеть больше не нужна: приложение просит отладку слушать и локальный порт 5555. Он открыт во всех
  сетях телефона, но пускает только ключи, которым телефон доверяет; выключатель — «Система» → «Доступ» →
  «Запуск без Wi‑Fi», а уже открытый порт закроет перезагрузка.
- **С компьютера**: `adb shell sh /storage/emulated/0/Android/data/com.unrealvision/files/start.sh`.
- **«Отладка по USB» должна оставаться включённой** — приложение включает её само.
- Ключ хранится зашифрованным (Android Keystore), процесс принимает вызовы только от самого приложения.

Без доступа тоже можно: приложения открываются прямо на очках, по одному.

## Ограничения

- **Защищённое видео** (Netflix, банки) Android не показывает в окнах; такие приложения открываются прямо на очках.
- **Samsung** при подключении экрана включает DeX и может не пускать чужие приложения на внешний дисплей.
- **120 Гц** требуют прошивки очков с этим режимом и включаются в «Дополнительно» → «Частота». Сама частоту приложение не
  меняет: при смене картинка на секунду пропадает, и Android снова спрашивает о дублировании.
- Окна дальше третьего работают на 60 Гц, чтобы телефон не грелся.

## English

**Unreal Vision** is a free, open-source Android app for **Nreal Air / XREAL Air AR glasses** (also Air 2, Air 2 Pro,
Air 2 Ultra) connected over USB-C (DisplayPort Alt Mode).

- **A desktop around you** — up to six virtual monitors and free windows between them, in any mix. Take a window by its
  title bar: to the edge for a half, to a corner for a quarter, to the top to fill the screen, or out into space.
- **Everything back in its place** — screens, windows, sizes and order are kept by themselves and return after the glasses,
  the app or the phone were off. Plug the glasses in and it starts.
- **No phone in your hand** — a mouse, a keyboard (Alt+Tab, Win+arrows), a gamepad, the glasses' buttons, your head (nod to
  click) and, once switched on, your voice all work at once; whatever moves leads. The phone can be a black touchpad or an air mouse.
- **The lock button darkens only the phone** — the glasses go on, touches in the pocket do not count.
- **A little 6DoF** — near things shift against far ones as your head turns about the neck, and with the phone standing on
  the desk its front camera follows your head, so that windows answer to leaning. Its pictures are neither kept nor sent anywhere.
- **Ground glass and springs** — panels blur and bend what is behind them, things keep the speed of your hand.
- **3DoF stabilisation** from the glasses' own sensors, with walking and tremor smoothed away; true **stereo depth**,
  **3D video** (SBS / top-bottom) in any app, and a **VR player** for 360° and VR180.
- **Notifications** on the glasses, if you want them.
- **No root, no Shizuku, no PC**: one-time pairing with the phone's own *Wireless debugging* starts a shell-level helper.

Download the APK: [dist/UnrealVision-0.7.2.apk](https://github.com/maxawer/unreal-vision/raw/claude/cool-knuth-f6zdde/dist/UnrealVision-0.7.2.apk).
Requires Android 11+ and a phone whose USB-C port outputs video. Developed for an ASUS ROG Phone 8 (Android 16).
What is new in 0.7 is covered by tests but has not run on the phone and glasses yet.

*Unreal Vision is an independent project and is not affiliated with or endorsed by XREAL (formerly Nreal). Nreal and XREAL
are trademarks of their respective owner.*

## Ключевые слова / Keywords

Nreal Air, XREAL Air, XREAL Air 2, XREAL Air 2 Pro, XREAL Air 2 Ultra, AR glasses,
smart glasses, AR-очки, умные очки, очки дополненной реальности, AR glasses Android app,
XREAL Beam alternative, Nebula alternative, Spacewalker alternative, Samsung DeX alternative,
desktop mode, virtual display, virtual monitor, multi-monitor, multiple monitors, multi-display,
мультидисплей, несколько мониторов, виртуальный монитор, виртуальный экран, второй экран,
second screen, external display Android, DisplayPort Alt Mode, USB-C display, 3DoF, head
tracking, IMU, gyroscope, стабилизация экрана, экран в пространстве, screen anchoring, air mouse,
аэромышь, touchpad, тачпад, head mouse, hands-free control, управление головой, launcher,
лаунчер для очков, floating windows, split screen, 120 Hz, ROG Phone, Android 16, wireless
debugging, ADB, no root, без root, Shizuku alternative, stereoscopic 3D, SBS 3D video,
side-by-side, top-bottom, 3D-видео, стерео, объёмное изображение, VR player, VR-плеер, 360 video,
видео 360, VR180, Cardboard, virtual cinema, виртуальный кинотеатр, screen distance, размер экрана,
spatial computing, spatial desktop, desktop session restore, window snapping,
мышь и клавиатура для очков, gamepad, voice control, neck model, 6DoF, face tracking, пространственный компьютер.

## Что проверить в первую очередь

Новое в 0.7 на телефоне и очках ещё не запускалось. При первом тесте удобно идти от простого к сложному:

1. **Обновить и открыть.** Доступ остаётся от прошлой версии; если приложение просит — «Настроить».
2. **Подключить очки**: работа начнётся сама (или кнопкой «Начать»). На очках спросят, сколько экранов поставить.
3. **Окна.** Открыть два-три приложения, взять окно за заголовок: к краю, в угол, к верху, в сторону от экрана.
4. **Отключить и снова подключить кабель**: всё должно вернуться само. Потом то же — закрыв приложение и после
   перезагрузки телефона (кнопка «Продолжить»).
5. **Кнопка блокировки**: нажать — телефон гаснет, очки продолжают; нажать ещё раз — телефон включается. Затем вынуть
   кабель, пока телефон погашен: он должен включиться сам.
6. **Мышь, клавиатура, геймпад** — по одному, потом вместе. Без них — голова: кивок нажимает.
7. **Наклоны головы**: телефон вертикально на столе, включить в «Вид», наклониться к окну и в сторону.
8. **Уведомления в очках**, «Объём», 3D-видео, VR-плеер.

Если что-то пошло не так: «Настройки» → «Система» → «Доступ» → «Журнал» → «Скопировать». С компьютера:
`adb logcat -s UnrealVision UnrealVisionPriv UnrealVisionUsb`.

## Сборка

Нужны JDK 21 и Android SDK (platform 35, build-tools 35).

```sh
./gradlew assembleDebug        # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # тесты
./gradlew testDebugUnitTest -PuiShots --tests "*preview.*Shots*"   # снимки интерфейса в build/ui-shots
```

Debug-сборка подписывается фиксированным публичным ключом из `keystore/`, чтобы сборки с CI и с локальной машины
ставились друг поверх друга. Для публикации используйте свой ключ.

## Как это устроено

```
com.unrealvision
├─ core/          чистая логика без Android (покрыта тестами)
│   ├─ desk/      рабочий стол: экраны, окна, зоны, указатель как луч, запись на диск
│   ├─ workspace/ что и в каком порядке открывать после перезапуска, надёжный файл, чужие задачи
│   ├─ input/     мышь, клавиатура, геймпад, кнопки очков, кивки, тачпад, голосовые команды
│   ├─ tracking/  поворот головы по датчикам, модель шеи, лицо в камере, привязка к пространству, ходьба
│   ├─ layout/    куда на картинке попадает каждая плоскость; кадры для двух глаз
│   ├─ motion/    пружины и скорость руки
│   ├─ power/     кнопка блокировки и погашенный экран телефона
│   ├─ start/     первая настройка по шагам и что сказать, если что-то не так
│   ├─ settings/  поиск по настройкам
│   ├─ notice/    какие уведомления показывать на очках
│   ├─ glasses/   USB-протокол очков: пакеты MCU и IMU, режимы дисплея
│   └─ scenery/   окружения, нарисованные кодом
├─ session/       оркестратор: рабочий стол, сохранение, ввод со всех устройств, телефон во время работы, сервис
├─ scene/         всё, что рисуется на очках: окна виртуальных дисплеев, экраны, курсор, кадры для двух глаз
├─ shell/         оболочка на очках: дом, док, пункт управления, меню, окружения, сообщения
├─ ui/            дизайн-система: матовое стекло, движение, настройки — одни для очков и телефона
├─ phone/         экраны телефона: главный, первая настройка, пульт, компьютер, кино
├─ privileged/    служебный процесс с правами shell: виртуальные дисплеи, ввод, мыши и геймпады, кнопка
│                 блокировки, питание панели телефона, задачи приложений
├─ adb/           встроенный клиент отладки: сопряжение по коду, ключи, подключение по TLS и по локальному порту
├─ camera/        лицо в передней камере для наклонов головы (LiteRT, всё на телефоне)
├─ glasses/       USB-драйвер очков (режим 2D/3D, частота, поток IMU)
├─ vr/            VR-плеер
├─ stream/        экран компьютера в очках (приёмная часть, в приложении пока не показана; программа для Windows ещё не готова)
├─ input/         движок курсора, указка
└─ a11y/          служба специальных возможностей: сочетания клавиш, кнопки громкости, текст голосом и
                    запасной путь без встроенного доступа
```

Протокол очков реализован по открытым драйверам сообщества (nrealAirLinuxDriver, ar-drivers-rs); приёмы работы от
имени shell — по образцу scrcpy; клиент отладки — библиотека libadb-android. Лицо находят открытые сети MediaPipe
(Apache 2.0). Шрифт — [Inter](https://rsms.me/inter/) (SIL OFL), значки — [Phosphor](https://phosphoricons.com/) (MIT);
лицензии лежат в [docs/licenses](docs/licenses).

## Поддержка и участие / Support

- Ошибки и идеи — в [Issues](https://github.com/maxawer/unreal-vision/issues/new/choose) (есть шаблоны; приложите
  журнал: «Настройки» → «Система» → «Доступ»).
- [История версий](CHANGELOG.md) · [Как собрать и предложить изменения](CONTRIBUTING.md) · [Безопасность](SECURITY.md).
- Понравилось? Поставьте ⭐ — так проект проще найти другим владельцам XREAL / Nreal Air.
