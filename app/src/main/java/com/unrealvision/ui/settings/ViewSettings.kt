package com.unrealvision.ui.settings

import android.Manifest
import com.unrealvision.Stabilization
import com.unrealvision.core.shell.SizeStep
import com.unrealvision.phone.PermissionActivity
import com.unrealvision.phone.permitted
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.FollowSketch
import com.unrealvision.ui.Look
import com.unrealvision.ui.SceneryStrip
import com.unrealvision.ui.SizeSketch
import com.unrealvision.ui.TextSketch
import com.unrealvision.ui.Ui
import kotlin.math.abs

/** How large windows look; what stands between two of these was set in the control centre. */
val SizeStep.title: String
    get() = when (this) {
        SizeStep.COMPACT -> "Компактный"
        SizeStep.NORMAL -> "Обычный"
        SizeStep.LARGE -> "Большой"
        SizeStep.CINEMA -> "Кинозал"
    }

private val SizeStep.hint: String
    get() = when (this) {
        SizeStep.COMPACT -> "Больше окон видно сразу."
        SizeStep.NORMAL -> "Точка в точку: самый чёткий текст."
        SizeStep.LARGE -> "Док уступает место окнам. Ведите курсор вниз — он выедет."
        SizeStep.CINEMA -> "Больше, чем видно сразу: осматривайтесь. Док выезжает снизу."
    }

/** Of a window as wide as a new one is, how much of the view it takes. */
private const val WINDOW_SHARE = 0.725f

private val SIZES = SizeStep.entries.map { step -> Look<SizeStep?>(step, step.title, step.hint) { SizeSketch(it, step.factor * WINDOW_SHARE) } }

private val FOLLOWING = listOf(
    Look(Stabilization.FOLLOW, "Идут за мной", "Повернётесь — плавно догонят.") { FollowSketch(it, FollowSketch.How.ALONG) },
    Look(Stabilization.FIXED, "Стоят на месте", "Как мебель: остаются там, где поставили.") { FollowSketch(it, FollowSketch.How.STAY) },
    Look(Stabilization.OFF, "Перед глазами", "Всегда посередине, куда ни посмотрите.") { FollowSketch(it, FollowSketch.How.GLUED) },
)

/** The size of the text in windows, as Android's density. */
private val TEXTS = listOf("Мельче" to 170, "Обычный" to 200, "Крупнее" to 235, "Крупный" to 270)
    .map { (name, density) -> Look(density, name) { TextSketch(it, density / 200f) } }

private fun picture(ui: Ui) = if (ui.phone) 56 else 64

internal val viewSettings = listOf(
    Setting(SettingsPage.VIEW, "Размер", "окна мелко крупно большой маленький масштаб диагональ дюймы кинозал увеличить уменьшить") {
        form.label("Размер")
        form.pictures(SIZES, picture(ui), { SizeStep.of(prefs.windowSize) }) { step -> step?.let { prefs.windowSize = it.factor } }
    },
    Setting(SettingsPage.VIEW, "Окна", "окно следуют идут за мной стоят на месте закрепить перед глазами стабилизация висят голова поворот") {
        form.label("Окна")
        form.pictures(FOLLOWING, picture(ui) + 8, { prefs.stabilization }) { prefs.stabilization = it }
    },
    Setting(SettingsPage.VIEW, "Текст в окнах", "мелко крупно больше меньше шрифт буквы читать плохо видно масштаб dpi") {
        form.label("Текст в окнах")
        form.pictures(TEXTS, picture(ui), { TEXTS.minBy { abs(it.value - prefs.spaceWindowDpi) }.value }) { prefs.spaceWindowDpi = it }
    },
    Setting(SettingsPage.VIEW, "Расстояние", "далеко близко глубина метры дальше ближе") {
        form.gap()
        form.near("Расстояние", listOf("Близко" to 100, "Обычно" to 150, "Далеко" to 300), { prefs.windowDistanceCm }, "Размер не меняется, меняется глубина.") {
            prefs.windowDistanceCm = it.toInt()
        }
    },
    Setting(SettingsPage.VIEW, "Объём", "3d 3д стерео объемный глубина два глаза") {
        form.toggle("Объём", { prefs.stereoDepth }, "Каждому глазу своя картинка. До 90 Гц.") { prefs.stereoDepth = it }
    },
    Setting(SettingsPage.VIEW, "Наклоны головы", "камера лицо наклониться приблизиться движение 6dof подойти") {
        form.toggle("Наклоны головы", { prefs.followHead && ui.context.permitted(Manifest.permission.CAMERA) }, {
            if (prefs.stabilization == Stabilization.OFF) "Окна «Перед глазами» на наклон не отвечают." else VisionSession.headState ?: HEAD_HINT
        }) { on ->
            if (on) allowed(Manifest.permission.CAMERA) { prefs.followHead = true } else prefs.followHead = false
        }
    },
    Setting(SettingsPage.VIEW, "Окружение", "фон обои комната закат сияние ночь студия картинка вокруг", place = Place.PHONE) {
        form.label("Окружение")
        val strip = SceneryStrip(ui) { prefs.scenery = it }
        form.add(strip)
        form.live { strip.show(prefs.scenery) }
        form.note("Комната — это то, что вокруг вас на самом деле.")
    },
)

private const val HEAD_HINT = "Телефон стоит на столе и видит лицо: наклонитесь — окна сдвинутся, как настоящие."

/** Does [then] once the phone may use what [permission] is for. */
internal fun Rows.allowed(permission: String, then: () -> Unit) = PermissionActivity.ask(ui.context, permission) { granted ->
    if (granted) then()
    form.refresh()
}
