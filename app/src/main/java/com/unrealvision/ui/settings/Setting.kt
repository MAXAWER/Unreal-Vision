package com.unrealvision.ui.settings

import android.content.Context
import com.unrealvision.Prefs
import com.unrealvision.R
import com.unrealvision.core.settings.Findable
import com.unrealvision.core.settings.Search
import com.unrealvision.core.shell.SizeStep
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Form
import com.unrealvision.ui.Ui

/** The pages of the settings. One without a [parent] is a topic of its own in the list. */
enum class SettingsPage(val title: String, val icon: Int, val parent: SettingsPage? = null) {
    VIEW("Вид", R.drawable.uv_space),
    DESK("Рабочий стол", R.drawable.uv_displays),
    CONTROL("Управление", R.drawable.uv_mouse),
    PHONE("Телефон", R.drawable.uv_phone),
    SYSTEM("Система", R.drawable.uv_shield),
    MORE("Дополнительно", R.drawable.uv_sliders),

    SCREENS("Экраны", R.drawable.uv_displays, DESK),
    TOUCHPAD("Телефон в руке", R.drawable.uv_phone, CONTROL),
    MOUSE("Мышь и клавиатура", R.drawable.uv_mouse, CONTROL),
    SHORTCUTS("Сочетания клавиш", R.drawable.uv_keyboard, MOUSE),
    GAMEPAD("Геймпад", R.drawable.uv_gamepad, CONTROL),
    HEAD("Голова", R.drawable.uv_head, CONTROL),
    BUTTONS("Кнопки очков", R.drawable.uv_glasses, CONTROL),
    VOICE("Голос", R.drawable.uv_voice, CONTROL),
    GLASSES("Очки", R.drawable.uv_glasses, SYSTEM),
    TROUBLE("Если что-то не так", R.drawable.uv_help, SYSTEM),
    ABOUT("О приложении", R.drawable.uv_info, SYSTEM),
    POINTER("Указка", R.drawable.uv_air, MORE),
    AXES("Картинка движется не туда", R.drawable.uv_move, MORE),
    DIRECT("Открываются прямо на очках", R.drawable.uv_glasses, MORE),
    ;

    companion object {
        val topics = entries.filter { it.parent == null }
    }
}

/** What shows the settings: the pages of the phone, or the panel on the glasses. */
interface SettingsHost {
    /** Leads to [page]; from there it goes back to where one came from. */
    fun open(page: SettingsPage)
}

/** Builds rows into [form]; the same rows serve a page and what a search has found. */
class Rows(val ui: Ui, val form: Form, private val host: SettingsHost) {
    val prefs: Prefs get() = VisionSession.prefs

    /** A line that leads to [page]. */
    fun link(page: SettingsPage, value: () -> String = { "" }) = form.link(page.title, value) { host.open(page) }

    fun open(page: SettingsPage) = host.open(page)
}

/** Where a setting is to be seen; what is only there for the search is shown on its page in another way. */
enum class Place { EVERYWHERE, PHONE, SEARCH }

/**
 * One setting: the page it is on, its name, the everyday words it is found by, and how its row is
 * built. [group] is the heading it stands under. All of them together are [Settings.all]; the pages
 * and the search are views of that list.
 */
class Setting(
    val page: SettingsPage, val title: String, words: String = "", val group: String = "",
    private val place: Place = Place.EVERYWHERE,
    /** Named where the same control stands in two places: a search shows it once. */
    val control: String = title, val build: Rows.() -> Unit,
) {
    val findable = Findable(title, words, page.title)

    fun shownOn(phone: Boolean) = place == Place.EVERYWHERE || phone && place == Place.PHONE

    /** One without a name is only there for the page. */
    fun foundOn(phone: Boolean) = title.isNotEmpty() && (place == Place.SEARCH || shownOn(phone))
}

/** Every setting there is, in the order of the pages. */
object Settings {
    val all: List<Setting> = viewSettings + deskSettings + controlSettings + phoneSettings + systemSettings + moreSettings

    fun on(page: SettingsPage, phone: Boolean): List<Setting> = all.filter { it.page == page && it.shownOn(phone) }

    fun find(query: String, phone: Boolean): List<Setting> =
        Search.find(query, all.filter { it.foundOn(phone) }) { it.findable }.distinctBy { it.control }.take(MOST)

    /** Fills [rows] with [page]. */
    fun build(page: SettingsPage, rows: Rows) {
        var group = ""
        for (setting in on(page, rows.ui.phone)) {
            if (setting.group != group) {
                group = setting.group
                rows.form.section(group)
            }
            setting.build(rows)
        }
    }

    /** More than that is no answer. */
    private const val MOST = 14
}

/** What is chosen on a topic's page, for its line in the list. */
fun now(context: Context, topic: SettingsPage): String = when (topic) {
    SettingsPage.VIEW -> SizeStep.of(VisionSession.prefs.windowSize)?.title ?: "Свой размер"
    SettingsPage.DESK -> screensNow(context)
    SettingsPage.CONTROL -> VisionSession.prefs.controlNow()
    SettingsPage.SYSTEM -> systemNow()
    else -> ""
}
