package com.unrealvision.stream

/** What the user is told, in Russian, when pairing or streaming does not go as planned. */
object UvMessages {
    const val NOT_PAIRED = "Сначала выполните сопряжение"
    const val NO_ANSWER = "Компьютер не отвечает"
    const val CANNOT_CONNECT =
        "Не удалось подключиться к компьютеру. Проверьте, что Unreal Vision на нём запущен и телефон в той же сети"
    const val CONNECTION_LOST = "Связь с компьютером потеряна"
    const val CONNECTION_BROKEN = "Связь с компьютером нарушена"
    const val INCOMPATIBLE = "Программа на компьютере несовместима с этой версией приложения"
    const val HOST_CLOSED = "Компьютер закрыл подключение"
    const val HOST_NOT_AUTHENTIC = "Компьютер не подтвердил подлинность. Выполните сопряжение заново"
    const val WRONG_PIN = "Неверный PIN-код"
    const val WRONG_PIN_FINAL = "Неверный PIN-код. Начните сопряжение заново"
    const val PIN_FORMAT = "PIN-код — это 6 цифр"
    const val PAIRING_ABORTED = "Компьютер прервал сопряжение"
    const val PAIRED = "Сопряжение выполнено"
    const val STORE_FAILED = "Не удалось сохранить сопряжение"
    const val DECODER_FAILED = "Телефон не может декодировать видео с компьютера"

    /** The reason of a REJECT. */
    fun reject(reason: Int): String = when (reason) {
        UvProtocol.REJECT_WRONG_PIN -> WRONG_PIN
        UvProtocol.REJECT_CANCELLED -> "Сопряжение отменено на компьютере"
        UvProtocol.REJECT_TIMED_OUT -> "Время сопряжения истекло"
        UvProtocol.REJECT_BUSY -> "На компьютере уже идёт другое сопряжение"
        UvProtocol.REJECT_UNKNOWN_DEVICE -> "Компьютер не знает этот телефон. Выполните сопряжение заново"
        UvProtocol.REJECT_BAD_PROOF -> "Компьютер не принял подтверждение. Выполните сопряжение заново"
        UvProtocol.REJECT_PAIRING_OFF -> "Сопряжение выключено в настройках программы на компьютере"
        else -> "Компьютер отклонил подключение (код $reason)"
    }

    /** The reason of a STOP sent by the host. */
    fun stop(reason: Int): String = when (reason) {
        UvProtocol.STOP_USER -> "Трансляция остановлена на компьютере"
        UvProtocol.STOP_ERROR -> "Трансляция остановлена из-за ошибки на компьютере"
        UvProtocol.STOP_REPLACED -> "Компьютер начал трансляцию на другое устройство"
        else -> "Трансляция остановлена"
    }
}

/** A failure with a message for the user; [rejectReason] is the host's REJECT reason, or 0. */
class UvLinkException(val userMessage: String, val rejectReason: Int = 0) : UvProtocolException(userMessage)
