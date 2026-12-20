package com.twig.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.LayoutInflater
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.pm.PackageInfoCompat
import com.twig.app.R

/**
 * About: version, licence, the fork statement, and **both** project addresses.
 *
 * Each address has its own copy button (not one shared "copy link" — with two links that
 * would be ambiguous), and tapping an address also opens it. NPlore is a fork of Twig; the
 * upstream address is kept for attribution, the NPlore one for this build's own source.
 */
object AboutDialog {
    fun show(activity: AppCompatActivity) {
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_about, null)
        val twigUrl = SettingsActivity.TWIG_PROJECT_URL
        val nploreUrl = SettingsActivity.NPLORE_PROJECT_URL

        val version = runCatching {
            val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
            activity.getString(R.string.about_version, info.versionName ?: "", PackageInfoCompat.getLongVersionCode(info))
        }.getOrDefault("")
        view.findViewById<TextView>(R.id.version).text = version
        view.findViewById<TextView>(R.id.license).text = "GPL-3.0-only"
        val twigView = view.findViewById<TextView>(R.id.twig_url).apply { text = twigUrl }
        val nploreView = view.findViewById<TextView>(R.id.nplore_url).apply { text = nploreUrl }

        // The fork has no public repository yet: keep the row (it documents where it will go)
        // but never offer a button that would copy an empty string.
        val copyNplore = view.findViewById<android.view.View>(R.id.copy_nplore)
        copyNplore.visibility = if (nploreUrl.isEmpty()) android.view.View.GONE else android.view.View.VISIBLE

        fun copy(url: String) {
            (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("NPlore", url))
            Toast.makeText(activity, R.string.info_copied, Toast.LENGTH_SHORT).show()
        }

        fun open(url: String) {
            runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure {
                    copy(url)
                    Toast.makeText(activity, R.string.about_no_browser, Toast.LENGTH_LONG).show()
                }
        }

        view.findViewById<TextView>(R.id.twig_url).setOnClickListener { open(twigUrl) }
        if (nploreUrl.isNotEmpty()) nploreView.setOnClickListener { open(nploreUrl) }
        view.findViewById<android.view.View>(R.id.copy_twig).setOnClickListener { copy(twigUrl) }
        if (nploreUrl.isNotEmpty()) copyNplore.setOnClickListener { copy(nploreUrl) }

        val title = ClosableDialogTitle(activity, R.string.settings_about)
        val dialog = AlertDialog.Builder(activity)
            .setCustomTitle(title)
            .setView(view)
            .create()
        title.closeDialogOnClick(dialog)
        dialog.show()
    }
}
