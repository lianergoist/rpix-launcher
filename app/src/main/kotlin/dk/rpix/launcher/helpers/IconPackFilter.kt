package dk.rpix.launcher.helpers

/**
 * What an icon pack's `appfilter.xml` says (step 5.4 of the plan): which of its drawables stands
 * for which app, and how to fit the apps it has no icon for, with a background, a mask, a frame
 * on top and a scale.
 *
 * This is the format of ADW and Nova that nearly every icon pack ships. Kept free of Android so
 * it can be tested on the JVM: [IconPacks] reads the XML and passes each tag to [addTag].
 */
class IconPackFilter {
    private val drawables = HashMap<String, String>()

    /** Drawables to put behind an app without an icon of its own; one is picked per app. */
    val backs = ArrayList<String>()
    var mask: String? = null
        private set
    var front: String? = null
        private set

    /** How big the app's own icon is drawn on [backs], 1 being the whole icon. */
    var scale = 1f
        private set

    val size: Int
        get() = drawables.size

    /** The drawables the pack gives to apps, some of them more than once. */
    val drawableNames: Collection<String>
        get() = drawables.values

    /** True if the pack only gives icons for the apps it lists. */
    val themesOthers: Boolean
        get() = backs.isNotEmpty() || mask != null || front != null

    /** Takes one tag of the file, with [attribute] giving its attributes by name. */
    fun addTag(name: String, attribute: (String) -> String?) {
        when (name) {
            "item" -> {
                val component = attribute("component")?.let(::parseComponent) ?: return
                val drawable = attribute("drawable")?.takeIf { it.isNotBlank() } ?: return
                // the first entry for a component wins, as in other launchers
                drawables.putIfAbsent(component, drawable)
            }

            // <iconback img1="a" img2="b"/>
            "iconback" -> (1..MAX_IMAGES).mapNotNullTo(backs) { attribute("img$it")?.takeIf(String::isNotBlank) }
            "iconmask" -> mask = attribute("img1")?.takeIf(String::isNotBlank) ?: mask
            "iconupon" -> front = attribute("img1")?.takeIf(String::isNotBlank) ?: front
            "scale" -> attribute("factor")?.toFloatOrNull()?.takeIf { it > 0f && it <= MAX_SCALE }?.let { scale = it }
        }
    }

    /** The pack's drawable for an activity, or null when the pack has none for it. */
    fun drawableFor(packageName: String, activityName: String): String? =
        drawables["$packageName/$activityName"]

    /** The background for an app without an icon of its own: always the same one for that app. */
    fun backFor(packageName: String, activityName: String): String? {
        if (backs.isEmpty()) return null
        val index = Math.floorMod("$packageName/$activityName".hashCode(), backs.size)
        return backs[index]
    }

    companion object {
        private const val MAX_IMAGES = 20
        private const val MAX_SCALE = 2f

        /**
         * "ComponentInfo{pkg/cls}" as "pkg/cls", with a class name that starts with a dot made
         * whole; null for what is not a component, e.g. the ":CALENDAR" entries of some packs.
         */
        fun parseComponent(text: String): String? {
            val inner = text.trim().removePrefix("ComponentInfo{").removeSuffix("}")
            val slash = inner.indexOf('/')
            if (slash <= 0 || slash == inner.lastIndex) return null
            val packageName = inner.substring(0, slash).trim()
            var className = inner.substring(slash + 1).trim()
            if (className.startsWith(".")) className = packageName + className
            if (packageName.isEmpty() || className.isEmpty()) return null
            return "$packageName/$className"
        }
    }
}
