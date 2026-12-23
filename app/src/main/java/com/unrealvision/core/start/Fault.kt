package com.unrealvision.core.start

/** Something that keeps part of the app from working although the rest does; the worst first. */
enum class Fault(val title: String, val action: String) {
    CRASHED("В прошлый раз был сбой", "Журнал"),
    ACCESS("Окна не открываются", "Настроить"),
    GLASSES("Нет связи с очками", "Разрешить"),
    CONTROLS("Мышь и кнопки громкости не работают", "Исправить"),
    OVERLAY("Курсор виден не везде", "Разрешить"),
    NOTIFICATIONS("Уведомления выключены", "Включить"),
    ;

    companion object {
        /** The one row there is room for: more of them would only be a list of complaints. */
        fun worst(found: Set<Fault>): Fault? = entries.firstOrNull { it in found }
    }
}
