package com.unrealvision.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Form
import com.unrealvision.ui.PageStack
import com.unrealvision.ui.PhonePage
import com.unrealvision.ui.SearchField
import com.unrealvision.ui.Ui
import com.unrealvision.ui.settings.Rows
import com.unrealvision.ui.settings.Settings
import com.unrealvision.ui.settings.SettingsHost
import com.unrealvision.ui.settings.SettingsPage
import com.unrealvision.ui.settings.SettingsResults
import com.unrealvision.ui.settings.now
import com.unrealvision.ui.spread
import com.unrealvision.ui.Design as D

/**
 * The settings on the phone: a list of topics that says what is chosen in each, and one page after
 * the other behind it. What the pages show is in ui/settings and the same on the glasses.
 */
class SettingsActivity : Activity(), SettingsHost {
    /** A page that lies on the stack; null is the list of topics. */
    private class Opened(val page: SettingsPage?, val view: PhonePage, val search: SearchField?, val refresh: () -> Unit)

    private lateinit var ui: Ui
    private lateinit var stack: PageStack
    private val path = ArrayList<Opened>()
    private val handler = Handler(Looper.getMainLooper())
    private val listener: () -> Unit = { refresh() }

    /** Some of what is shown changes without a word: what is connected, how the head is followed. */
    private val look = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, LOOK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        ui = Ui.forPhone(this)
        stack = PageStack(ui)
        ui.spread(this, stack)
        stack.followBack(this) { if (!endSearch()) finishAfterTransition() }
        stack.onTurned = { front ->
            // What was left behind has nothing to show any more.
            while (path.size > 1 && path.last().view !== front) path.removeAt(path.size - 1)
            refresh()
        }
        // Asked for one page, that is all there is: back leads to who asked.
        val asked = savedInstanceState?.getStringArray(PATH) ?: arrayOf(intent.getStringExtra(PAGE).orEmpty())
        for (name in asked) push(SettingsPage.entries.firstOrNull { it.name == name }, animate = false)
        savedInstanceState?.getStringArray(QUERIES)?.forEachIndexed { index, query -> if (query.isNotEmpty()) path[index].search?.text = query }
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putStringArray(PATH, path.map { it.page?.name.orEmpty() }.toTypedArray())
        state.putStringArray(QUERIES, path.map { it.search?.text.orEmpty() }.toTypedArray())
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
        VisionSession.addListener(listener)
        VisionSession.prefs.addListener(listener)
        look.run()
    }

    override fun onPause() {
        handler.removeCallbacks(look)
        VisionSession.prefs.removeListener(listener)
        VisionSession.removeListener(listener)
        VisionSession.setPhoneActivity(null)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = leave()

    private fun leave() {
        if (!stack.pop() && !endSearch()) finishAfterTransition()
    }

    /** From what was found it goes back to the whole list first. False when nothing was searched for. */
    private fun endSearch(): Boolean {
        val field = path.last().search?.takeIf { it.text.isNotEmpty() } ?: return false
        field.text = ""
        field.hideKeyboard()
        return true
    }

    private fun refresh() {
        path.lastOrNull()?.refresh?.invoke()
    }

    override fun open(page: SettingsPage) {
        path.last().search?.hideKeyboard()
        if (page == SettingsPage.SCREENS) startActivity(Intent(this, ScreensActivity::class.java)) else push(page, animate = true)
    }

    private fun push(page: SettingsPage?, animate: Boolean) {
        val view = PhonePage(ui, page?.title ?: "Настройки") { leave() }
        view.column.clipToPadding = false
        val form = Form(ui)
        if (page == null) topics(form) else Settings.build(page, Rows(ui, form, this))
        // The two long lists can be searched from their top.
        val found = SettingsResults(ui, this).takeIf { page == null || page == SettingsPage.MORE }
        val search = found?.let { addSearch(view.column, form.column, it) }
        view.column.addView(form.column, ui.lp(Ui.MATCH))
        path += Opened(page, view, search) {
            form.refresh()
            found?.refresh()
        }
        stack.push(view, animate)
    }

    private fun topics(form: Form) {
        for (page in SettingsPage.topics) {
            if (page == SettingsPage.MORE) form.gap()
            form.link(page.title, { now(this, page) }, page.icon) { open(page) }
        }
    }

    /** A field that shows what is [found] in place of [list]. */
    private fun addSearch(column: LinearLayout, list: View, found: SettingsResults): SearchField {
        found.view.visibility = View.GONE
        val field = SearchField(ui, "Найти настройку") { query ->
            val asked = query.isNotBlank()
            if (asked) found.find(query)
            found.view.visibility = if (asked) View.VISIBLE else View.GONE
            list.visibility = if (asked) View.GONE else View.VISIBLE
        }
        column.addView(field, ui.lp(Ui.MATCH, bottom = D.SPACE))
        column.addView(found.view, ui.lp(Ui.MATCH))
        return field
    }

    companion object {
        private const val PAGE = "page"
        private const val PATH = "path"
        private const val QUERIES = "queries"
        private const val LOOK_MS = 1000L

        /** Opens the settings, at [page] or at the list of topics. */
        fun open(context: Context, page: SettingsPage? = null) {
            // The choice of screens is an activity of its own.
            val intent = if (page == SettingsPage.SCREENS) Intent(context, ScreensActivity::class.java)
            else Intent(context, SettingsActivity::class.java).putExtra(PAGE, page?.name)
            context.startOnPhone(intent)
        }
    }
}
