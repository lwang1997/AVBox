package com.github.avbox.osc.ui

import kotlin.test.Test

/**
 * 复现 CMP 1.13 资源 locale 回退行为（繁体回归定位用）。
 * internals 全走反射绕过 @InternalResourceApi opt-in。
 */
class CmpLocaleFallbackTest {

    private fun q(name: String, value: String): Any =
        Class.forName("org.jetbrains.compose.resources.$name").constructors
            .first { it.parameterTypes.size == 1 }
            .newInstance(value)

    private fun env(language: String, script: String, region: String): Any {
        val cls = Class.forName("org.jetbrains.compose.resources.ResourceEnvironment")
        val theme = Class.forName("org.jetbrains.compose.resources.ThemeQualifier")
            .declaredFields.first { it.name == "LIGHT" }.get(null)
        val density = Class.forName("org.jetbrains.compose.resources.DensityQualifier")
            .declaredFields.first { it.name == "MDPI" }.get(null)
        val ctor = cls.constructors.first()
        return ctor.newInstance(q("LanguageQualifier", language), q("ScriptQualifier", script), q("RegionQualifier", region), theme, density)
    }

    private fun dumpCtors() {
        for (cn in listOf("ResourceItem", "Resource", "ResourceEnvironment")) {
            val cls = Class.forName("org.jetbrains.compose.resources.$cn")
            for (c in cls.constructors) {
                println("[locale-fallback] $cn ctor: ${c.parameterTypes.joinToString(",")}")
            }
        }
    }

    private fun pick(language: String, script: String, region: String): String = try {
        val itemClass = Class.forName("org.jetbrains.compose.resources.ResourceItem")
        val itemCtor = itemClass.constructors.first { it.parameterTypes.size == 4 }
        fun item(qualifiers: Set<Any>, path: String): Any =
            itemCtor.newInstance(qualifiers, path, 0L, 44L)
        val items = setOf(
            item(setOf(q("LanguageQualifier", "zh"), q("ScriptQualifier", "Hant")), "values-b+zh+Hant/strings.commonMain.cvr"),
            item(setOf(q("LanguageQualifier", "en")), "values-en/strings.commonMain.cvr"),
            item(setOf(q("LanguageQualifier", "zh")), "values-zh/strings.commonMain.cvr"),
            item(emptySet(), "values/strings.commonMain.cvr"),
        )
        val resClass = Class.forName("org.jetbrains.compose.resources.StringResource")
        val resCtor = resClass.constructors.first { it.parameterTypes.size == 3 }
        val res = resCtor.newInstance("string:test", "test", items)

        val m = Class.forName("org.jetbrains.compose.resources.ResourceEnvironmentKt")
            .declaredMethods.first { it.name == "getResourceItemByEnvironment" }
        m.isAccessible = true
        val picked = m.invoke(null, res, env(language, script, region))
        val pm = picked.javaClass.methods.firstOrNull { it.name.startsWith("getPath") && it.parameterTypes.isEmpty() }
            ?: error("no getPath on " + picked.javaClass)
        pm.isAccessible = true
        pm.invoke(picked).toString()
    } catch (t: Throwable) {
        val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
        "[ERR] " + cause.javaClass.name + ":" + cause.message + " at " +
            cause.stackTrace.firstOrNull()?.toString()
    }

    @Test
    fun matrix() {
        dumpCtors()
        for (case in listOf(
            listOf("zh", "", "CN"),
            listOf("zh", "Hans", "CN"),
            listOf("zh", "Hant", "TW"),
            listOf("en", "", "US"),
            listOf("fr", "", "FR"),
        )) {
            val r = runCatching { pick(case[0], case[1], case[2]) }
            println("[locale-fallback] ${case.joinToString("/")} -> ${r.getOrElse { it.toString() }}")
        }
        val cur = Class.forName("androidx.compose.ui.text.intl.Locale").methods.firstOrNull { it.name == "getCurrent" }
        println("[locale-fallback] Locale.getCurrent accessible=${cur != null}")
    }
}
