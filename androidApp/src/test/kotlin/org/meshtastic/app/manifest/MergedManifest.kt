/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.meshtastic.app.manifest

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

enum class ComponentKind {
    ACTIVITY,
    SERVICE,
    RECEIVER,
    PROVIDER,
}

data class UsesFeature(val name: String?, val glEsVersion: Int?, val required: Boolean)

data class ManifestIntentFilter(val actions: Set<String>, val categories: Set<String>, val hasData: Boolean)

data class ManifestComponent(
    val kind: ComponentKind,
    val name: String,
    val targetActivity: String?,
    val exported: Boolean,
    val enabled: Boolean,
    val enabledAttribute: String?,
    val requiredDisplayCategory: String?,
    val intentFilters: List<ManifestIntentFilter>,
)

class MergedManifest
private constructor(
    val packageName: String,
    val permissions: Set<String>,
    val features: List<UsesFeature>,
    val applicationMetaData: Map<String, String?>,
    val queriedIntentActions: Set<String>,
    val components: List<ManifestComponent>,
) {
    fun activity(name: String) = component(ComponentKind.ACTIVITY, name)

    fun service(name: String) = component(ComponentKind.SERVICE, name)

    fun exportedActivityClasses(): List<String> =
        components.filter { it.kind == ComponentKind.ACTIVITY && it.exported }.map { it.targetActivity ?: it.name }

    private fun component(kind: ComponentKind, name: String) = components.firstOrNull {
        it.kind == kind && it.name == name
    }

    companion object {
        const val PATH_PROPERTY = "meshtastic.mergedManifest"

        fun load(): MergedManifest {
            val path = checkNotNull(System.getProperty(PATH_PROPERTY)) { "$PATH_PROPERTY is not set by the test task" }
            return parse(File(path).readText())
        }

        fun parse(xml: String): MergedManifest {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            val root = factory.newDocumentBuilder().parse(org.xml.sax.InputSource(StringReader(xml))).documentElement
            val packageName = root.getAttribute("package")
            val application = root.children("application").firstOrNull()

            val permissions =
                root
                    .childElements()
                    .filter { it.tagName.startsWith("uses-permission") }
                    .mapNotNull { it.attr("name") }
                    .toSet()

            val features =
                root.children("uses-feature").map {
                    UsesFeature(
                        name = it.attr("name"),
                        glEsVersion = it.attr("glEsVersion")?.let { v -> java.lang.Long.decode(v).toInt() },
                        required = it.boolAttr("required") ?: true,
                    )
                }

            val queriedIntentActions =
                root
                    .children("queries")
                    .flatMap { it.children("intent") }
                    .flatMap { it.children("action") }
                    .mapNotNull { it.attr("name") }
                    .toSet()

            val metaData =
                application?.children("meta-data").orEmpty().associate {
                    (it.attr("name") ?: "") to (it.attr("value") ?: it.attr("resource"))
                }

            val components =
                application?.childElements().orEmpty().mapNotNull { element ->
                    val kind =
                        when (element.tagName) {
                            "activity",
                            "activity-alias",
                            -> ComponentKind.ACTIVITY

                            "service" -> ComponentKind.SERVICE

                            "receiver" -> ComponentKind.RECEIVER

                            "provider" -> ComponentKind.PROVIDER

                            else -> return@mapNotNull null
                        }
                    val filters = element.children("intent-filter").map(::parseFilter)
                    ManifestComponent(
                        kind = kind,
                        name = qualify(packageName, element.attr("name").orEmpty()),
                        targetActivity = element.attr("targetActivity")?.let { qualify(packageName, it) },
                        exported =
                        element.boolAttr("exported") ?: (kind != ComponentKind.PROVIDER && filters.isNotEmpty()),
                        enabled = element.boolAttr("enabled") ?: true,
                        enabledAttribute = element.attr("enabled"),
                        requiredDisplayCategory = element.attr("requiredDisplayCategory"),
                        intentFilters = filters,
                    )
                }

            return MergedManifest(packageName, permissions, features, metaData, queriedIntentActions, components)
        }

        private fun parseFilter(filter: Element) = ManifestIntentFilter(
            actions = filter.children("action").mapNotNull { it.attr("name") }.toSet(),
            categories = filter.children("category").mapNotNull { it.attr("name") }.toSet(),
            hasData = filter.children("data").isNotEmpty(),
        )

        private fun qualify(packageName: String, name: String) = when {
            name.startsWith(".") -> packageName + name
            '.' !in name -> "$packageName.$name"
            else -> name
        }

        private fun Element.attr(name: String): String? = getAttributeNS(ANDROID_NS, name).takeIf { it.isNotEmpty() }

        private fun Element.boolAttr(name: String): Boolean? = when (attr(name)) {
            "true" -> true
            "false" -> false
            else -> null
        }

        private fun Element.childElements(): List<Element> = buildList {
            var node: Node? = firstChild
            while (node != null) {
                if (node is Element) add(node)
                node = node.nextSibling
            }
        }

        private fun Element.children(tag: String) = childElements().filter { it.tagName == tag }
    }
}
