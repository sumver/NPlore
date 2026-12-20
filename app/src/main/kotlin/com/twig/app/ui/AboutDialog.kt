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
 * About: version, licence, the fork statement, the upstream Twig project address, and the
 * NPlore project and website addresses.
 *
 * Each address has its own copy button (not one shared "copy link" — with several links that
 * would be ambiguous), and tapping an address also opens it. NPlore is a fork of Twig; the
 * upstream address is kept for attribution, the NPlore ones for this build's own source and
 * website.
 */
object AboutDialog {
    fun show(activity: AppCompatActivity) {
        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_about, null)
        val twigUrl = SettingsActivity.TWIG_PROJECT_URL
        val nploreUrl = SettingsActivity.NPLORE_PROJECT_URL
        val websiteUrl = SettingsActivity.NPLORE_WEBSITE_URL

        val version = runCatching {
            val info = activity.packageManager.getPackageInfo(activity.packageName, 0)
            activity.getString(R.string.about_version, info.versionName ?: "", PackageInfoCompat.getLongVersionCode(info))
        }.getOrDefault("")
        view.findViewById<TextView>(R.id.version).text = version
        view.findViewById<TextView>(R.id.license).text = "GPL-3.0-only"
        val twigView = view.findViewById<TextView>(R.id.twig_url).apply { text = twigUrl }
        val nploreView = view.findViewById<TextView>(R.id.nplore_url).apply { text = nploreUrl }
        val websiteView = view.findViewById<TextView>(R.id.nplore_website_url).apply { text = websiteUrl }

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

        twigView.setOnClickListener { open(twigUrl) }
        nploreView.setOnClickListener { open(nploreUrl) }
        websiteView.setOnClickListener { open(websiteUrl) }
        view.findViewById<android.view.View>(R.id.copy_twig).setOnClickListener { copy(twigUrl) }
        view.findViewById<android.view.View>(R.id.copy_nplore).setOnClickListener { copy(nploreUrl) }
        view.findViewById<android.view.View>(R.id.copy_nplore_website).setOnClickListener { copy(websiteUrl) }

        val title = ClosableDialogTitle(activity, R.string.settings_about)
        val dialog = AlertDialog.Builder(activity)
            .setCustomTitle(title)
            .setView(view)
            .create()
        title.closeDialogOnClick(dialog)
        dialog.show()
    }
}
