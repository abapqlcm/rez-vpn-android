/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.strongswan.android.R
import org.strongswan.android.rez.data.ConnState
import org.strongswan.android.rez.data.VpnRepository
import org.strongswan.android.rez.data.VpnUiState
import org.strongswan.android.ui.VpnProfileControlActivity

/**
 * Home screen widget: status of the VPN and a one tap connect / disconnect
 * button.  Connecting goes through the same control activity as the app
 * (VPN permission, password prompt); disconnecting needs no screen.
 */
class RezWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        VpnRepository.init(context)
        render(context, manager, ids, VpnRepository.state.value)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_DISCONNECT) {
            VpnRepository.init(context)
            VpnRepository.disconnect()
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val ACTION_DISCONNECT = "com.rez.vpn.widget.DISCONNECT"
        private var last: Pair<ConnState, String?>? = null

        /** called by [VpnRepository] whenever the state changes */
        fun refresh(context: Context, state: VpnUiState) {
            val key = state.conn to (state.profile?.uuid + "|" + state.profile?.name + "|" + state.profile?.location?.city)
            if (key == last) return
            last = key
            val m = AppWidgetManager.getInstance(context) ?: return
            val ids = m.getAppWidgetIds(ComponentName(context, RezWidget::class.java))
            if (ids.isNotEmpty()) render(context, m, ids, state)
        }

        private fun render(context: Context, m: AppWidgetManager, ids: IntArray, s: VpnUiState) {
            val v = RemoteViews(context.packageName, R.layout.rez_widget)
            val on = s.conn == ConnState.CONNECTED
            val busy = s.conn == ConnState.CONNECTING || s.conn == ConnState.DISCONNECTING
            v.setTextViewText(R.id.widget_status, when (s.conn) {
                ConnState.CONNECTED -> "Connected"
                ConnState.CONNECTING -> "Connecting\u2026"
                ConnState.DISCONNECTING -> "Disconnecting\u2026"
                ConnState.ERROR -> "Connection failed"
                ConnState.NO_PROFILE -> "No profile"
                else -> "Disconnected"
            })
            val p = s.profile
            val sub = when {
                p == null -> "Tap to import a profile"
                p.location != null -> "${p.location.city} \u2022 ${p.name}"
                else -> p.name
            }
            v.setTextViewText(R.id.widget_profile, sub)
            v.setImageViewResource(R.id.widget_dot, when {
                on -> R.drawable.rez_widget_dot_on
                busy -> R.drawable.rez_widget_dot_busy
                s.conn == ConnState.ERROR -> R.drawable.rez_widget_dot_err
                else -> R.drawable.rez_widget_dot_off
            })
            v.setInt(R.id.widget_root, "setBackgroundResource", if (on) R.drawable.rez_widget_bg_on else R.drawable.rez_widget_bg)
            v.setInt(R.id.widget_button, "setBackgroundResource", if (on || busy) R.drawable.rez_widget_btn_on else R.drawable.rez_widget_btn_off)
            v.setImageViewResource(R.id.widget_power, if (on || busy) R.drawable.rez_widget_power_dark else R.drawable.rez_widget_power_cyan)
            v.setContentDescription(R.id.widget_button, if (on || busy) "Disconnect" else "Connect")

            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val openApp = PendingIntent.getActivity(context, 1, Intent(context, RezActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED), flags)
            val action = when {
                on || busy || s.conn == ConnState.ERROR -> PendingIntent.getBroadcast(context, 2,
                    Intent(context, RezWidget::class.java).setAction(ACTION_DISCONNECT), flags)
                p != null -> PendingIntent.getActivity(context, 3, Intent(context, VpnProfileControlActivity::class.java)
                    .setAction(VpnProfileControlActivity.START_PROFILE)
                    .putExtra(VpnProfileControlActivity.EXTRA_VPN_PROFILE_UUID, p.uuid)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
                else -> openApp
            }
            v.setOnClickPendingIntent(R.id.widget_button, action)
            v.setOnClickPendingIntent(R.id.widget_root, openApp)
            m.updateAppWidget(ids, v)
        }
    }
}
