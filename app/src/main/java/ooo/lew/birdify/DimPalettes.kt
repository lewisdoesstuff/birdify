package ooo.lew.birdify

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodHook.MethodHookParam
import de.robv.android.xposed.XposedBridge
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/**
 * Repaints X's dark theme from lights out to the classic Twitter dim.
 *
 * X 12.52 dropped its own dim theme: the theme enum is down to STANDARD and
 * LIGHTS_OUT, and both dark settings now get lights out. Its Compose colours
 * come from two palettes, each a data class with a light and a dark instance:
 * HorizonThemeColors for the timeline and most screens, and XColors for the
 * design-system surfaces such as the app bar, bottom nav and sheets.
 *
 * Each palette has a light and a dark instance. Where a palette carries an
 * isLight boolean flag (XColors, and HorizonThemeColors before X 12.54), that
 * flag distinguishes them directly; where R8 strips it (HorizonThemeColors
 * from X 12.54), its background colour field is found by printing and checked
 * for darkness instead. Whenever a dark instance is built, its lights-out greys
 * are swapped for the dim greys in place, before anything reads it. Light
 * instances are left alone, as is every colour not in [dim], so brand colours,
 * text and scrims keep X's values. The swap is idempotent, so copies made from
 * an already dim instance come out the same.
 *
 * Targets finds both classes by their toString labels.
 */
object DimPalettes {

    private const val LOG = "birdify"

    /** Lights-out RGB to dim RGB. Alpha is kept, so translucent glass follows. */
    private val dim = mapOf(
        0x030303 to 0x15202B, // app and cell background, XColors backgroundPrimary
        0x141414 to 0x1C2C3C, // XColors backgroundSecondary and backgroundSheets
        0x262626 to 0x22303C, // XColors backgroundTertiary
        0x242424 to 0x22303C, // glass behind the bars
        0x121314 to 0x192734, // highlighted cell
        0x15181C to 0x192734, // tombstone
        0x2F3336 to 0x38444D, // divider, border and tertiary
        0x7C838A to 0x8899A6, // secondary text
    )

    private data class Spec(val key: String, val name: String, val backgroundLabel: String)

    private val specs = listOf(
        Spec(Targets.HORIZON_COLORS, "HorizonThemeColors", "appBackground"),
        Spec(Targets.X_COLORS, "XColors", "backgroundPrimary"),
    )

    private val logged = mutableSetOf<String>()

    fun hook() {
        for (spec in specs) {
            try {
                hook(spec)
            } catch (t: Throwable) {
                XposedBridge.log("$LOG: dim unavailable for ${spec.name}: $t")
            }
        }
    }

    private fun hook(spec: Spec) {
        val palette = Targets.type(spec.key)
        if (palette == null) {
            XposedBridge.log("$LOG: dim has no ${spec.name}, it stays lights out")
            return
        }
        val fields = palette.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
        val booleans = fields.filter { it.type == Boolean::class.javaPrimitiveType }
        val colours = fields.filter { it.type == Long::class.javaPrimitiveType }
        colours.forEach { it.isAccessible = true }

        val checkLight: (Any) -> Boolean = if (booleans.size == 1) {
            val flag = booleans[0].apply { isAccessible = true }
            val fn: (Any) -> Boolean = { instance -> flag.getBoolean(instance) }
            fn
        } else {
            val detector = lazy { resolveLightDetector(palette, spec, booleans.isNotEmpty()) }
            val fn: (Any) -> Boolean = { instance -> detector.value(instance) }
            fn
        }

        XposedBridge.hookAllConstructors(palette, Repaint(spec.name, checkLight, colours))
        XposedBridge.log("$LOG: dim hook installed on ${spec.name} (${palette.name}, ${colours.size} colours)")
    }

    private fun resolveLightDetector(
        palette: Class<*>,
        spec: Spec,
        hasBooleans: Boolean,
    ): (Any) -> Boolean {
        if (hasBooleans) {
            val isLight = Targets.printedField(palette, "isLight", Boolean::class.javaPrimitiveType!!)
            if (isLight != null) {
                XposedBridge.log("$LOG: dim reads ${palette.name}.${isLight.name} for ${spec.name}.isLight")
                return { instance -> isLight.getBoolean(instance) }
            }
        }
        val bg = Targets.printedField(palette, spec.backgroundLabel, Long::class.javaPrimitiveType!!)
        if (bg != null) {
            XposedBridge.log("$LOG: dim reads ${palette.name}.${bg.name} for ${spec.name}.${spec.backgroundLabel}")
            return { instance -> isLightColor(bg.getLong(instance)) }
        }
        XposedBridge.log("$LOG: ${spec.name} has neither isLight nor ${spec.backgroundLabel}, it stays lights out")
        return { true }
    }

    private class Repaint(
        private val name: String,
        private val isLight: (Any) -> Boolean,
        private val colours: List<Field>,
    ) : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            val palette = param.thisObject ?: return
            if (isLight(palette)) return
            var swapped = 0
            for (field in colours) {
                val replacement = dimmed(field.getLong(palette)) ?: continue
                field.setLong(palette, replacement)
                swapped++
            }
            if (swapped > 0 && synchronized(logged) { logged.add(name) }) {
                XposedBridge.log("$LOG: dark $name repainted dim, $swapped colours")
            }
        }
    }

    /** True for light sRGB backgrounds and conservatively true for non-sRGB colours. */
    private fun isLightColor(color: Long): Boolean {
        if (color and 0xFFFFFFFFL != 0L) return true
        val rgb = (color ushr 32).toInt()
        val r = (rgb ushr 16) and 0xFF
        val g = (rgb ushr 8) and 0xFF
        val b = rgb and 0xFF
        return r + g + b >= 384
    }

    /**
     * Compose packs an sRGB Color into a ULong with the ARGB in the high word
     * and zero below it; any other colour space sets the low bits, and is left
     * alone.
     */
    private fun dimmed(color: Long): Long? {
        if (color and 0xFFFFFFFFL != 0L) return null
        val argb = (color ushr 32).toInt()
        val rgb = dim[argb and 0xFFFFFF] ?: return null
        return (((argb and 0xFF000000.toInt()) or rgb).toLong() and 0xFFFFFFFFL) shl 32
    }
}
