package com.lightningkite.lightningserver.admin

import com.lightningkite.kiteui.Routable
import com.lightningkite.kiteui.forms.ColumnInfo
import com.lightningkite.kiteui.forms.defaultColumns
import com.lightningkite.kiteui.forms.nowByMinute
import com.lightningkite.kiteui.models.*
import com.lightningkite.kiteui.navigation.DefaultJson
import com.lightningkite.kiteui.navigation.Page
import com.lightningkite.lightningserver.db.ModelCache
import com.lightningkite.reactive.context.reactive
import com.lightningkite.services.database.Condition
import kotlinx.serialization.builtins.ListSerializer
import com.lightningkite.kiteui.views.*
import com.lightningkite.kiteui.views.direct.*
import com.lightningkite.lightningserver.networking.LsHttpMethod
import com.lightningkite.lightningserver.typed.ServerHealth
import com.lightningkite.reactive.context.ReactiveContext
import com.lightningkite.reactive.context.invoke
import com.lightningkite.reactive.core.MutableReactive
import com.lightningkite.reactive.core.remember
import com.lightningkite.reactive.extensions.asyncReactive
import com.lightningkite.reactive.extensions.withWrite
import com.lightningkite.services.data.HealthStatus
import kotlinx.serialization.builtins.serializer
import kotlin.math.roundToInt
import kotlin.time.Clock.System.now
import kotlin.time.Duration.Companion.minutes

@Routable("/")
class HomePage : Page {
    override fun ElementWriter.CanAddTheme.render() {
        frame {
            gravity(Align.Center, Align.Stretch).sizeConstraints(width = 40.rem).scrolls.col {
                h1 {
                    ::content { adminServer.invoke().schema.baseUrl.substringAfter("://") }
                }
                subtext { ::content { "${environmentFor(serverUrl()).label} server" } }
                shownWhen { adminAuthentication() == null }.card.col {
                    h3("You're not signed in")
                    text("Sign in from the Account menu at the top right to see this server's collections and status.")
                }
                pinnedViews()
                card.col {
                    h2("Settings")
                    settingRow(
                        "Enable destructive actions",
                        {
                            val until = adminSettings().unlockDestructiveActions?.plus(30.minutes)
                            if (unlockDestructiveActions() && until != null)
                                "Bulk delete and import are unlocked for ${(until - nowByMinute()).inWholeMinutes.coerceAtLeast(1)} more minutes."
                            else "Unlocks bulk delete and import for 30 minutes."
                        },
                        unlockDestructiveActions.withWrite {
                            adminSettings.value =
                                adminSettings.value.copy(unlockDestructiveActions = if (it) now() else null)
                        }
                    )
                    settingRow(
                        "Live Data",
                        { "Lets pages switch to live updates over the server's update socket." },
                        adminSettings.lens(get = { it.liveData }, modify = { o, it -> o.copy(liveData = it) })
                    )
                    separator()
                    subtext("Forms")
                    settingRow(
                        "Show Hidden Fields",
                        { "Shows fields the server marks as hidden." },
                        adminSettings.lens(get = { it.showHiddenFields }, modify = { o, it -> o.copy(showHiddenFields = it) })
                    )
                    settingRow(
                        "Edit Unrecommended Fields",
                        { "Lets you edit fields that are normally read-only, such as IDs and denormalized values." },
                        adminSettings.lens(get = { it.editAllFields }, modify = { o, it -> o.copy(editAllFields = it) })
                    )
                    settingRow(
                        "Developer Views",
                        { "Offers JSON, hex and CSV views, and a menu on each field to choose how it is shown or edited." },
                        adminSettings.lens(get = { it.developerRenderers }, modify = { o, it -> o.copy(developerRenderers = it) })
                    )
                    settingRow(
                        "Fields in Declared Order",
                        { "Lists fields in the order the model declares them, instead of most important first." },
                        adminSettings.lens(get = { it.fieldsInDeclaredOrder }, modify = { o, it -> o.copy(fieldsInDeclaredOrder = it) })
                    )
                    settingRow(
                        "Size Fields to Their Content",
                        { "Draws a short field, such as a number, a date or a code, only as wide as its value needs, instead of the form's full width." },
                        adminSettings.lens(get = { it.sizeFieldsToContent }, modify = { o, it -> o.copy(sizeFieldsToContent = it) })
                    )
                    row {
                        expanding.col {
                            gap = 0.rem
                            text("List Related Records Up To")
                            subtext("A record's page lists the records pointing at it when there are at most this many, and links to them otherwise.  0 always links.")
                        }
                        centered.sizeConstraints(width = 5.rem).fieldTheme.numberInput {
                            align = Align.End
                            content bind adminSettings.lens(
                                get = { it.inlineRelatedUpTo.toDouble() },
                                modify = { o, it -> o.copy(inlineRelatedUpTo = it?.toInt()?.coerceAtLeast(0) ?: 0) }
                            )
                        }
                    }
                    separator()
                    subtext("Developer")
                    settingRow(
                        "Show Endpoints",
                        { "Adds the API endpoint explorer to the navigation." },
                        adminSettings.lens(get = { it.showEndpoints }, modify = { o, it -> o.copy(showEndpoints = it) })
                    )
                }
                shownWhen { adminAuthentication() != null }.card.col {
                    h2("Server Status")
                    val status = asyncReactive {
                        val endpoint = adminServer().health ?: return@asyncReactive null
                        val fetcher = adminServer().fetcher(adminAuthentication() ?: return@asyncReactive null)
                        val health =
                            fetcher(endpoint.path, LsHttpMethod.GET, Unit.serializer(), Unit, ServerHealth.serializer())
                        health
                    }
                    subtext {
                        ::content {
                            val features = status()?.features?.values
                            when {
                                adminServer().health == null -> "This server doesn't report its health."
                                features == null -> "Checking..."
                                features.all { it.level == HealthStatus.Level.OK } -> "All ${features.size} checks OK"
                                else -> "${features.count { it.level != HealthStatus.Level.OK }} of ${features.size} checks need attention"
                            }
                        }
                    }
                    row {
                        expanding.card.text {
                            ::content {
                                "CPU: ${status()?.loadAverageCpu?.let { (it * 100).roundToInt() } ?: "-"}%"
                            }
                        }
                        expanding.card.text {
                            ::content {
                                "Memory: ${status()?.memory?.usage?.let { (it * 100).roundToInt() } ?: "-"}%"
                            }
                        }
                    }
                    col {
                        forEach(remember { status()?.features?.entries?.sortedBy { it.key } ?: listOf() }) {
                            row {
                                dynamicTheme {
                                    when (it.value.level) {
                                        HealthStatus.Level.OK -> CardSemantic
                                        HealthStatus.Level.WARNING -> WarningSemantic
                                        HealthStatus.Level.URGENT -> DangerSemantic
                                        HealthStatus.Level.ERROR -> ErrorSemantic
                                    }
                                }
                                expanding.text { ::content { it.key } }
                                text { ::content { it.value.additionalMessage ?: it.value.level.name } }
                            }
                        }
                    }
                }

            }
        }
    }

    /** A card per pinned saved view, with how many records it matches; one that can't be opened is shown disabled with Delete. */
    private fun ViewWriter.pinnedViews() {
        shownWhen { adminAuthentication() != null && savedViews().any { it.pinned } }.col {
            h2("Pinned views")
            rowWrapping {
                reactive {
                    clearChildren()
                    val server = adminServer()
                    for (view in savedViews().filter { it.pinned }) {
                        val model = server.models[view.collection]
                        val problem = view.problemWarned(model?.serializer)
                        if (model == null || problem != null) sizeConstraints(width = 18.rem).card.col {
                            themeChoice += DisabledSemantic
                            text(view.name)
                            subtext("Can't be opened.  $problem")
                            button {
                                text("Delete")
                                onClick { changeSavedViews { it - view } }
                            }
                        } else sizeConstraints(width = 18.rem).card.link {
                            to = { CollectionAdminPage(view.collection).also { it.showView(view) } }
                            col {
                                gap = 0.rem
                                text(view.name)
                                subtext(collectionTitle(view.collection))
                                h3 {
                                    @Suppress("UNCHECKED_CAST")
                                    val mc = model.cache(adminAuthentication()) as ModelCache<UnknownModel, UnknownId>
                                    val count = mc.count(view.matching(mc.serializer))
                                    ::content { count().toString() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** A switch with its name and, beneath it, what it does. */
    private fun ViewWriter.settingRow(title: String, description: ReactiveContext.() -> String, checked: MutableReactive<Boolean>) {
        row {
            expanding.col {
                gap = 0.rem
                text(title)
                subtext { ::content { description() } }
            }
            centered.switch { this.checked bind checked }
        }
    }
}
