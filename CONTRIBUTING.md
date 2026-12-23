# Участие / Contributing

Ошибки и идеи — в [Issues](https://github.com/maxawer/unreal-vision/issues/new/choose)
(для проблем со встроенным доступом приложите журнал: «Настройки» → «Система» → «Доступ»).

## Сборка / Build
Нужны JDK 21 и Android SDK (compileSdk 35). Из корня проекта:

```
./gradlew testDebugUnitTest assembleDebug lintDebug
```

или `./build-apk.sh` / `build-apk.bat`. APK — в `app/build/outputs/apk/debug/`.

## Правила / Guidelines
- Kotlin, Android Views без сторонних UI-библиотек; чистая логика — в `core/` с unit-тестами.
- Команды, которые отправляются в ADB, — только ASCII (библиотека считает длину в символах).
- Тексты интерфейса — на русском; изменения поведения описывайте в `CHANGELOG.md`.
- Проверяйте на устройстве с очками, если меняете вывод, ввод или стабилизацию, и пишите в PR,
  на чём проверяли.
