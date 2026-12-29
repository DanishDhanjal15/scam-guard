package com.scamguard.app

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.scamguard.core.AppFacts
import com.scamguard.core.AppResult
import com.scamguard.core.AppRisk

object Apps {
    const val TESTKIT = "com.scamguard.testkit"

    fun isMoney(pkg: String) = pkg in AppRisk.moneyApps || pkg in Store.extraMoneyApps || (BuildConfig.DEBUG && pkg == TESTKIT)

    fun label(ctx: Context, pkg: String): String = runCatching {
        ctx.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() }
    }.getOrDefault(pkg)

    private fun enabledIn(ctx: Context, key: String) =
        Settings.Secure.getString(ctx.contentResolver, key).orEmpty().split(':').map { it.substringBefore('/') }.filter { it.isNotBlank() }.toSet()

    fun accessibility(ctx: Context) = enabledIn(ctx, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)

    fun check(ctx: Context, pkg: String): AppResult? = runCatching {
        val info = ctx.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        check(ctx, info, accessibility(ctx), enabledIn(ctx, "enabled_notification_listeners"), admins(ctx))
    }.getOrNull()

    fun scanAll(ctx: Context): List<AppResult> {
        val acc = accessibility(ctx); val notif = enabledIn(ctx, "enabled_notification_listeners"); val adm = admins(ctx)
        return ctx.packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            .filter { it.packageName != ctx.packageName }
            .mapNotNull { check(ctx, it, acc, notif, adm) }
            .filter { !it.facts.system }
            .sortedWith(compareByDescending<AppResult> { it.score }.thenBy { it.facts.label.lowercase() })
    }

    private fun admins(ctx: Context) =
        ctx.getSystemService(DevicePolicyManager::class.java).activeAdmins.orEmpty().map { it.packageName }.toSet()

    @Suppress("DEPRECATION")
    private fun installer(pm: PackageManager, pkg: String) = runCatching {
        if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName else pm.getInstallerPackageName(pkg)
    }.getOrNull()

    private fun check(ctx: Context, p: PackageInfo, acc: Set<String>, notif: Set<String>, adm: Set<String>): AppResult? {
        val ai = p.applicationInfo ?: return null
        val pm = ctx.packageManager
        val requested = p.requestedPermissions?.toList().orEmpty()
        val flags = p.requestedPermissionsFlags
        val granted = requested.filterIndexed { i, _ -> flags != null && flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }
        return AppRisk.check(
            AppFacts(
                pkg = p.packageName, label = pm.getApplicationLabel(ai).toString(), installer = installer(pm, p.packageName),
                system = ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
                granted = granted.toSet(), requested = requested.toSet(),
                accessibilityOn = p.packageName in acc, notificationAccessOn = p.packageName in notif,
                deviceAdminOn = p.packageName in adm, hasLauncherIcon = pm.getLaunchIntentForPackage(p.packageName) != null,
            )
        )
    }
}
