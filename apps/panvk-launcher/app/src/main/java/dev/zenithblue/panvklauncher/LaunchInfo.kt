package dev.zenithblue.panvklauncher

import android.content.Context
import java.io.File

/** One line of the launch card: what it is, what is installed, and whether it is usable. */
data class LaunchItem(
    val label: String,
    val name: String,
    val version: String,
    val missing: Boolean = false
)

/**
 * Everything a launch will use, read from the real installed component metadata
 * (filesDir/contents/<type>/<ver>/profile.json, controller file) when the card opens.
 */
data class LaunchInfo(
    val rootfs: LaunchItem,
    val wine: LaunchItem,
    val fex: LaunchItem,
    val dxvk: LaunchItem,
    val dxvkEnabled: Boolean,
    val controller: LaunchItem,
    val exePath: String,
    val exeExists: Boolean,
    val arch: String
) {
    /** Components a game cannot start without. DXVK is optional (can be switched off). */
    val missing: List<LaunchItem> get() = listOf(rootfs, wine, fex).filter { it.missing }
}

object LaunchInfoResolver {
    /** [useDescription]: show the package's own profile.json description as its name (rootfs has no version number). */
    private fun item(ctx: Context, sc: Shortcut, type: String, label: String, name: String, useDescription: Boolean = false): LaunchItem {
        val c = ContentManager.current(ctx, type, sc.components)
        if (c == null) {
            // A choice that is gone does not count as missing: the start says so and offers PanPlay's build.
            val chosen = type in ComponentChoice.TYPES && (sc.components[type] ?: ComponentChoice.global(ctx)[type]) != null
            return LaunchItem(label, name, Lang.s(if (chosen) R.string.game_chosen_missing else R.string.component_none), missing = !chosen)
        }
        val shown = if (useDescription) c.description.ifEmpty { name } else name
        return LaunchItem(label, shown, versionLabel(c.versionName))
    }

    fun resolve(ctx: Context, sc: Shortcut): LaunchInfo {
        val exe = ShortcutStore.resolveExe(ctx, sc.exe, sc.components)
        val ctl = ControllerConfig.resolve(ctx, sc.id, exe)
        val dxvk = item(ctx, sc, "DXVK", "DXVK", "DXVK")
        return LaunchInfo(
            rootfs = item(ctx, sc, "imagefs", Lang.s(R.string.component_rootfs), "imagefs", useDescription = true),
            wine = item(ctx, sc, "Proton", "Wine", "Proton Wine"),
            fex = item(ctx, sc, "FEXCore", Lang.s(R.string.component_fex), "FEXCore"),
            dxvk = dxvk,
            dxvkEnabled = ContainerManager.isDxvkEnabled(ctx),
            controller = LaunchItem(Lang.s(R.string.settings_tab_controller), ctl.name, Lang.s(R.string.game_controller_output, Words(ctl.outputText))),
            exePath = exe,
            exeExists = File(exe).exists(),
            arch = if (sc.arch != "auto") sc.arch else (PeInfo.arch(exe) ?: Lang.s(R.string.game_arch_unknown))
        )
    }
}
