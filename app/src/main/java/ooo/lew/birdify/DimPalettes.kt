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
 * Each palette says which instance it is in its isLight flag. Whenever a dark
 * one is built, its lights-out greys are swapped for the dim greys in place,
 * before anything reads it. Light instances are left alone, as is every colour
 * not in [dim], so brand colours, text and scrims keep X's values. The swap is
 * idempotent, so copies made from an already dim instance come out the same.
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

    private val keys = listOf(
        Targets.HORIZON_COLORS to "HorizonThemeColors",
        Targets.X_COLORS to "XColors",
    )

    private val logged = mutableSetOf<String>()

    fun hook() {
        for ((key, name) in keys) {
            try {
                hook(key, name)
            } catch (t: Throwable) {
                XposedBridge.log("$LOG: dim unavailable for $name: $t")
            }
        }
    }

    private fun hook(key: String, name: String) {
        val palette = Targets.type(key)
        if (palette == null) {
            XposedBridge.log("$LOG: dim has no $name, it stays lights out")
            return
        }
        val fields = palette.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
        val isLight = fields.singleOrNull { it.type == Boolean::class.javaPrimitiveType }
        if (isLight == null) {
            XposedBridge.log("$LOG: $name has no single isLight flag, it stays lights out")
            return
        }
        val colours = fields.filter { it.type == Long::class.javaPrimitiveType }
        (colours + isLight).forEach { it.isAccessible = true }
        XposedBridge.hookAllConstructors(palette, Repaint(name, isLight, colours))
        XposedBridge.log("$LOG: dim hook installed on $name (${palette.name}, ${colours.size} colours)")
    }

    private class Repaint(
        private val name: String,
        private val isLight: Field,
        private val colours: List<Field>,
    ) : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            val palette = param.thisObject ?: return
            if (isLight.getBoolean(palette)) return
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
