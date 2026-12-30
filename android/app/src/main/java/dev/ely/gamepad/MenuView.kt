package dev.ely.gamepad

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class PairedPc(val name: String, val address: String)

interface MenuActions {
    fun play()
    fun exit()

    /** The skin, colors or layout changed. */
    fun appearanceChanged()

    /** The connection mode or its target changed. */
    fun connectionChanged()

    /** Null while the app may not use Bluetooth yet. */
    fun pairedPcs(): List<PairedPc>?
    fun allowBluetooth()
    fun makeVisible()
}

/** Connection, controller and appearance settings. Rebuilt from scratch when something changes. */
@SuppressLint("ViewConstructor", "SetTextI18n")
class MenuView(
    context: Context,
    private val settings: Settings,
    private val actions: MenuActions,
) : FrameLayout(context) {
    private enum class Section { CONNECT, CONTROLLER, APPEARANCE }

    private val dp = resources.displayMetrics.density
    private var theme = Theme(settings, context.assets)
    private var section = Section.CONNECT
    private var statusLabel: TextView? = null
    private var foundList: LinearLayout? = null
    private val found = sortedMapOf<String, String>() // address to name

    var status = LinkStatus(false, "")
        set(value) {
            field = value
            statusLabel?.text = describe(value)
        }

    init {
        isClickable = true // touches must not reach the controller underneath
        render()
    }

    fun pcFound(name: String, address: String) {
        if (found.put(address, name) != name) fillFound()
    }

    fun render() = dissolve(::build)

    private fun build() {
        theme = Theme(settings, context.assets)
        removeAllViews()
        foundList = null
        background = MenuBackdrop(theme, dp)

        val nav = column()
        nav.addView(text("I/O Pad", 24f, strong = true))
        statusLabel = text(describe(status), 13f, theme.tone(0.7f)).also { nav.addView(it, margins(bottom = 14)) }
        nav.addView(navItem("Play", false) { actions.play() })
        nav.addView(navItem("Connect", section == Section.CONNECT) { open(Section.CONNECT) })
        nav.addView(navItem("Controller", section == Section.CONTROLLER) { open(Section.CONTROLLER) })
        nav.addView(navItem("Appearance", section == Section.APPEARANCE) { open(Section.APPEARANCE) })
        nav.addView(navItem("Exit", false) { actions.exit() })

        val content = column()
        content.setPadding(px(if (theme.cyber) 4 else 20), px(if (theme.cyber) 4 else 18), px(20), px(20))
        when (section) {
            Section.CONNECT -> connect(content)
            Section.CONTROLLER -> controller(content)
            Section.APPEARANCE -> appearance(content)
        }

        val row = LinearLayout(context)
        row.addView(scroll(nav), LinearLayout.LayoutParams(px(220), MATCH_PARENT))
        val sheet = scroll(content)
        if (!theme.cyber) {
            sheet.background = PanelDrawable(theme, dp, theme.tone(0.08f), null)
            sheet.clipToOutline = true
        }
        row.addView(sheet, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = px(28) })
        addView(row, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        requestApplyInsets()
    }

    override fun onApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
        val cutout = insets.displayCutout
        setPadding(
            maxOf(cutout?.safeInsetLeft ?: 0, px(24)), px(18),
            maxOf(cutout?.safeInsetRight ?: 0, px(24)), px(12),
        )
        return insets
    }

    private fun open(target: Section) {
        section = target
        render()
    }

    // Sections

    private fun connect(into: LinearLayout) {
        into.heading("Connection")
        into.choices(Mode.entries.map { it.label }, settings.mode.ordinal) {
            settings.mode = Mode.entries[it]
            found.clear()
            actions.connectionChanged()
            render()
        }
        when (settings.mode) {
            Mode.WIFI -> wifi(into)
            Mode.USB -> {
                into.note("1.  Turn on USB debugging in this phone's developer options.")
                into.note("2.  Plug the phone into the PC and accept the prompt.")
                into.note("3.  Open I/O Pad on the PC. The phone connects by itself.")
                into.heading("Without USB debugging")
                into.note("Turn on USB tethering, then pick Wi-Fi above.")
            }
            Mode.BLUETOOTH -> bluetooth(into)
        }
    }

    private fun wifi(into: LinearLayout) {
        into.note(
            "Open I/O Pad on the PC. Both must share a network: the same Wi-Fi, " +
                "or this phone's hotspot."
        )
        into.heading("PCs found")
        foundList = column().also { into.addView(it) }
        fillFound()
        into.heading("Address")
        into.addView(field(settings.host, "192.168.1.20", InputType.TYPE_TEXT_VARIATION_URI) { choosePc(it, it) })
    }

    private fun fillFound() {
        val list = foundList ?: return
        list.removeAllViews()
        if (found.isEmpty()) list.note("Searching...")
        for ((address, name) in found) {
            list.addView(option("$name   $address", settings.host == address) { choosePc(address, name) }, margins(bottom = 6))
        }
    }

    private fun choosePc(address: String, name: String) {
        settings.host = address
        settings.hostName = name
        actions.connectionChanged()
        render()
    }

    private fun bluetooth(into: LinearLayout) {
        into.note("The PC sees a normal Bluetooth gamepad. Nothing to install there.")
        val pcs = actions.pairedPcs()
        if (pcs == null) {
            into.addView(option("Allow Bluetooth", true) { actions.allowBluetooth() }, margins(top = 12))
            return
        }
        into.heading("New PC")
        into.addView(option("Make this phone visible", false) { actions.makeVisible() })
        into.note("When the text under I/O Pad says \"Ready to pair\", add a Bluetooth device on the PC and choose this phone. Keep this app on screen meanwhile.")
        into.note("Already paired? With this app on screen, disconnect the phone in the PC's Bluetooth settings and connect it again. If that doesn't help, remove the pairing on both sides and pair anew.")
        into.heading("Paired devices")
        if (pcs.isEmpty()) into.note("None yet.")
        for (pc in pcs) {
            into.addView(option(pc.name, settings.bluetoothAddress == pc.address) {
                settings.bluetoothAddress = pc.address
                actions.connectionChanged()
                render()
            }, margins(bottom = 6))
        }
    }

    private fun controller(into: LinearLayout) {
        into.heading("Type")
        into.choices(listOf("Xbox", "PlayStation"), settings.layout.ordinal) {
            settings.layout = Layout.entries[it]
            changed()
        }
        into.heading("Triggers")
        into.choices(listOf("On / off", "Analog"), if (settings.analogTriggers) 1 else 0) {
            settings.analogTriggers = it == 1
            changed()
        }
        into.note("Analog: slide down on a trigger to pull it further.")
        into.heading("Vibrate on press")
        into.choices(listOf("Off", "On"), if (settings.haptics) 1 else 0) {
            settings.haptics = it == 1
            changed()
        }
    }

    private fun appearance(into: LinearLayout) {
        into.heading("Style")
        into.choices(listOf("Cyberpunk", "Flat"), settings.skin.ordinal) {
            settings.skin = Skin.entries[it]
            changed()
        }
        into.colors("Background", BACKGROUNDS, settings.background) { color ->
            settings.background = color
            // Keep the controls visible, so that going from dark to light takes one tap.
            val readable = if (Theme.contrast(Color.BLACK, color) > Theme.contrast(Color.WHITE, color)) Color.BLACK else Color.WHITE
            if (Theme.contrast(settings.controls, color) < Theme.MIN_CONTRAST) settings.controls = readable
            if (Theme.contrast(settings.accent, color) < Theme.MIN_CONTRAST) settings.accent = readable
            true
        }
        into.colors("Controls", INKS, settings.controls) { color ->
            visible(color).also { if (it) settings.controls = color }
        }
        into.colors("Pressed", INKS, settings.accent) { color ->
            visible(color).also { if (it) settings.accent = color }
        }
        into.addView(option("Reset to black and white", false) {
            settings.background = Color.BLACK
            settings.controls = Color.WHITE
            settings.accent = Color.WHITE
            changed()
        }, margins(top = 18))
    }

    private fun visible(color: Int): Boolean {
        val ok = Theme.contrast(color, settings.background) >= Theme.MIN_CONTRAST
        if (!ok) toast("Too close to the background color")
        return ok
    }

    private fun changed() {
        actions.appearanceChanged()
        render()
    }

    private fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    // Building blocks

    private fun LinearLayout.heading(title: String) =
        addView(text(title, 16f, strong = true), margins(top = if (childCount == 0) 0 else 18, bottom = 8))

    private fun LinearLayout.note(body: String) =
        addView(text(body, 14f, theme.tone(0.75f)), margins(top = 8))

    private fun LinearLayout.choices(labels: List<String>, selected: Int, onPick: (Int) -> Unit) {
        val row = LinearLayout(context)
        labels.forEachIndexed { i, label ->
            row.addView(
                option(label, i == selected) { onPick(i) }.apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = px(8) },
            )
        }
        addView(row)
    }

    /** [onPick] returns whether the color was accepted. */
    private fun LinearLayout.colors(title: String, presets: Map<String, Int>, current: Int, onPick: (Int) -> Boolean) {
        heading(title)
        fun pick(color: Int) {
            if (onPick(color)) changed()
        }
        val row = LinearLayout(context)
        row.gravity = Gravity.CENTER_VERTICAL
        for ((name, color) in presets) {
            row.addView(View(context).apply {
                background = SwatchDrawable(theme, dp, color, color == current)
                contentDescription = "$title: $name"
                setOnClickListener { pick(color) }
            }, px(48), px(48))
        }
        row.addView(
            field("#%06X".format(current and 0xFFFFFF), "#RRGGBB", InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) {
                val color = if (Regex("#?[0-9a-fA-F]{6}").matches(it)) Color.parseColor("#" + it.removePrefix("#")) else null
                if (color == null) toast("Use a color like #FF8A1F") else pick(color)
            },
            LinearLayout.LayoutParams(px(120), WRAP_CONTENT).apply { marginStart = px(10) },
        )
        addView(row)
    }

    private fun navItem(label: String, selected: Boolean, onClick: () -> Unit): View {
        val color = if (selected) theme.on(theme.accent) else theme.controls
        return text(label, 16f, color, strong = true).apply {
            gravity = Gravity.CENTER_VERTICAL
            minHeight = px(48)
            if (theme.cyber) {
                background = NavDrawable(theme, dp, selected)
                setPadding(px(14), 0, px(30), px(6))
            } else {
                background = PanelDrawable(theme, dp, if (selected) theme.accent else null, null)
                setPadding(px(20), 0, px(20), 0)
            }
            isSelected = selected
            setOnClickListener { onClick() }
        }
    }

    private fun option(label: String, selected: Boolean, onClick: () -> Unit) = text(
        label, 15f, if (selected) theme.on(theme.accent) else theme.controls,
    ).apply {
        gravity = Gravity.CENTER_VERTICAL
        minHeight = px(48)
        setPadding(px(18), px(8), px(18), px(8))
        background = when {
            selected -> PanelDrawable(theme, dp, theme.accent, null)
            theme.cyber -> PanelDrawable(theme, dp, theme.background, theme.tone(0.45f))
            else -> PanelDrawable(theme, dp, theme.tone(0.18f), null)
        }
        isSelected = selected
        setOnClickListener { onClick() }
    }

    private fun field(value: String, hint: String, type: Int, onDone: (String) -> Unit) = EditText(context).apply {
        setText(value)
        this.hint = hint
        typeface = theme.regular
        textSize = 15f
        setTextColor(theme.controls)
        setHintTextColor(theme.tone(0.5f))
        minHeight = px(48)
        setPadding(px(18), px(8), px(18), px(8))
        background = PanelDrawable(theme, dp, theme.background, theme.tone(0.45f))
        inputType = InputType.TYPE_CLASS_TEXT or type
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE && text.isNotBlank()) onDone(text.toString().trim())
            false // also closes the keyboard
        }
    }

    private fun text(body: String, size: Float, color: Int = theme.controls, strong: Boolean = false) =
        TextView(context).apply {
            text = body
            textSize = size
            setTextColor(color)
            typeface = if (strong) theme.strong else theme.regular
        }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun scroll(child: View) = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(child)
    }

    private fun margins(top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, px(top), 0, px(bottom)) }

    private fun px(v: Int) = (v * dp).toInt()

    private fun describe(status: LinkStatus) =
        if (status.latency != null) "${status.text}, ${status.latency} ms" else status.text

    private companion object {
        val BACKGROUNDS = linkedMapOf(
            "black" to Color.BLACK, "slate" to 0xFF1F2328.toInt(), "wine" to 0xFF1A0616.toInt(),
            "white" to Color.WHITE, "lavender" to 0xFFE9E6F0.toInt(),
        )
        val INKS = linkedMapOf(
            "white" to Color.WHITE, "black" to Color.BLACK, "cyan" to 0xFF4FE3E8.toInt(),
            "orange" to 0xFFFF8A1F.toInt(), "crimson" to 0xFFE5173F.toInt(),
        )
    }
}
