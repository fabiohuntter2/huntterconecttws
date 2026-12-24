package com.fabiohuntter.huntterconnect.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import android.widget.Toast

/** Atalhos para telas do proprio Android. */
object SystemPanels {
    fun open(context: Context, action: String) {
        try { context.startActivity(Intent(action)) } catch (_: Exception) {
            try { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (_: Exception) {
                Toast.makeText(context, "Este aparelho não abriu essa tela.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun musicApps(context: Context) {
        try { context.startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)) } catch (_: Exception) {
            Toast.makeText(context, "Nenhum aplicativo de música compatível foi encontrado.", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Samsung: o painel com Dual Audio (marcar duas caixas) nao tem comando publico para outro app abrir,
     * por isso mostramos o passo a passo. Outras marcas: abre direto o painel de saida do Android.
     */
    fun audioOutput(activity: Activity) {
        if (!Build.MANUFACTURER.equals("samsung", ignoreCase = true)) { openMediaOutput(activity); return }
        AlertDialog.Builder(activity)
            .setTitle("Som em duas caixas (Dual Audio)")
            .setMessage(
                "1. Deixe as duas caixas Bluetooth conectadas ao celular.\n" +
                "2. Toque uma música (Spotify, YouTube…) com o som fora do silencioso.\n" +
                "3. Puxe o painel do topo da tela para baixo.\n" +
                "4. No cartão da música, toque no ícone de saída de áudio (alto-falante).\n" +
                "5. Marque as duas caixas.\n\n" +
                "Funciona com até duas caixas Bluetooth, de qualquer marca."
            )
            .setPositiveButton("Entendi", null)
            .setNeutralButton("Abrir Bluetooth") { _, _ -> open(activity, Settings.ACTION_BLUETOOTH_SETTINGS) }
            .show()
    }

    /**
     * Mesma sequencia da biblioteca AndroidX (SystemOutputSwitcherDialogController):
     * Android 14+ usa a funcao oficial; Android 12/13 avisa a SystemUI; Android 11 abre o painel antigo.
     */
    private fun openMediaOutput(c: Context) {
        val opened = try {
            (Build.VERSION.SDK_INT >= 34 && MediaRouter2.getInstance(c).showSystemOutputSwitcher()) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && systemUiBroadcast(c)) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && legacyPanel(c))
        } catch (_: Exception) { false }
        if (!opened) {
            Toast.makeText(c, "Este aparelho não abriu o painel Saída de mídia. Use o painel rápido.", Toast.LENGTH_LONG).show()
            open(c, Settings.ACTION_BLUETOOTH_SETTINGS)
        }
    }

    private fun systemUiBroadcast(c: Context): Boolean {
        val intent = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG").setPackage("com.android.systemui").putExtra("package_name", c.packageName)
        if (c.packageManager.queryBroadcastReceivers(intent, 0).none { isSystem(it.activityInfo?.applicationInfo) }) return false
        c.sendBroadcast(intent)
        return true
    }

    private fun legacyPanel(c: Context): Boolean {
        val intent = Intent("com.android.settings.panel.action.MEDIA_OUTPUT").putExtra("com.android.settings.panel.extra.PACKAGE_NAME", c.packageName)
        val target = c.packageManager.queryIntentActivities(intent, 0).firstOrNull { isSystem(it.activityInfo?.applicationInfo) } ?: return false
        c.startActivity(intent.setPackage(target.activityInfo.packageName))
        return true
    }

    private fun isSystem(info: ApplicationInfo?) = info != null && (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
}
