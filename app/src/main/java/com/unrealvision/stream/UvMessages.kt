package com.unrealvision.stream

/** What the user is told, in Russian, when pairing or streaming does not go as planned. */
object UvMessages {
    const val NOT_PAIRED = "Сначала подключите компьютер кодом с его экрана"
    const val NO_ANSWER = "Компьютер не отвечает"
    const val CANNOT_CONNECT =
        "Не удалось подключиться к компьютеру. Проверьте, что Unreal Vision на нём запущен и телефон в той же сети"
    const val CONNECTION_LOST = "Связь с компьютером потеряна"
    const val CONNECTION_BROKEN = "Связь с компьютером нарушена"
    const val INCOMPATIBLE = "Программа на компьютере другой версии. Обновите её"
    const val HOST_CLOSED = "Компьютер закрыл подключение"
    const val HOST_NOT_AUTHENTIC = "Это не тот компьютер, что был раньше. Подключите его заново"
    const val WRONG_PIN = "Код не подошёл. Попробуйте ещё раз"
    const val WRONG_PIN_FINAL = "Код не подошёл. Начните заново"
    const val PIN_FORMAT = "В коде шесть цифр"
    const val PAIRING_ABORTED = "Компьютер прервал подключение"
    const val PAIRED = "Компьютер подключён"
    const val STORE_FAILED = "Телефон не смог запомнить компьютер"
    const val DECODER_FAILED = "Телефон не может показать видео с компьютера"

    /** The reason of a REJECT. */
    fun reject(reason: Int): String = when (reason) {
        UvProtocol.REJECT_WRONG_PIN -> WRONG_PIN
        UvProtocol.REJECT_CANCELLED -> "Подключение отменено на компьютере"
        UvProtocol.REJECT_TIMED_OUT -> "Код устарел. Начните заново"
        UvProtocol.REJECT_BUSY -> "К компьютеру сейчас подключается другое устройство"
        UvProtocol.REJECT_UNKNOWN_DEVICE -> "Компьютер забыл этот телефон. Подключите его заново"
        UvProtocol.REJECT_BAD_PROOF -> "Компьютер не узнал этот телефон. Подключите его заново"
        UvProtocol.REJECT_PAIRING_OFF -> "Подключение новых телефонов выключено в программе на компьютере"
        else -> "Компьютер отклонил подключение (код $reason)"
    }

    /** The reason of a STOP sent by the host. */
    fun stop(reason: Int): String = when (reason) {
        UvProtocol.STOP_USER -> "Показ остановлен на компьютере"
        UvProtocol.STOP_ERROR -> "Показ прервался из-за ошибки на компьютере"
        UvProtocol.STOP_REPLACED -> "Компьютер показывает экран другому устройству"
        else -> "Показ остановлен"
    }
}

/** A failure with a message for the user; [rejectReason] is the host's REJECT reason, or 0. */
class UvLinkException(val userMessage: String, val rejectReason: Int = 0) : UvProtocolException(userMessage)
