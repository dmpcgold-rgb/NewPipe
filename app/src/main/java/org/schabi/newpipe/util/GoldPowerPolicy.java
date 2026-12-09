/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.PowerManager;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;

import org.schabi.newpipe.R;
import org.schabi.newpipe.player.GoldNetworkQuality.Transport;

/**
 * Lightweight battery and network policy. No polling, wake locks or background jobs.
 * Transport classification is also used for active video quality switching.
 */
public final class GoldPowerPolicy {
    private GoldPowerPolicy() { }

    public static boolean isBatteryLow(@NonNull final Context context) {
        final BatteryManager battery =
                ContextCompat.getSystemService(context, BatteryManager.class);
        final PowerManager power =
                ContextCompat.getSystemService(context, PowerManager.class);
        final int percentage = battery == null ? -1
                : battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        return (percentage >= 0 && percentage <= 20)
                || (power != null && power.isPowerSaveMode());
    }

    /**
     * Identifies the active Wi-Fi transport, including Wi-Fi networks marked as metered.
     *
     * @param context Android context
     * @return true when Wi-Fi is the active transport with Internet capability
     */
    public static boolean isOnWifi(@NonNull final Context context) {
        final ConnectivityManager network =
                ContextCompat.getSystemService(context, ConnectivityManager.class);
        if (network == null || network.getActiveNetwork() == null) {
            return false;
        }
        final NetworkCapabilities capabilities =
                network.getNetworkCapabilities(network.getActiveNetwork());
        return capabilities != null
                && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    /**
     * Allow maximum video resolution on Wi-Fi even when NewPipe Gold energy saving is active.
     *
     * @param context Android context
     * @return true if the user opted in and the current connection is Wi-Fi
     */
    public static boolean shouldUseMaxWifiQuality(@NonNull final Context context) {
        return EnergySaver.isEnabled(context)
                && PreferenceManager.getDefaultSharedPreferences(context).getBoolean(
                        context.getString(R.string.gold_wifi_max_quality_key), false)
                && isOnWifi(context);
    }

    public static Transport getQualityTransport(@NonNull final Context context) {
        final ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        final Network active = manager == null ? null : manager.getActiveNetwork();
        final NetworkCapabilities capabilities =
                active == null ? null : manager.getNetworkCapabilities(active);
        if (capabilities == null
                || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return Transport.OTHER;
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return Transport.WIFI;
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            return Transport.CELLULAR;
        }
        return Transport.OTHER;
    }

    public static boolean isOnCellular(@NonNull final Context context) {
        return getQualityTransport(context) == Transport.CELLULAR;
    }

    public static boolean isMetered(@NonNull final Context context) {
        final ConnectivityManager network =
                ContextCompat.getSystemService(context, ConnectivityManager.class);
        return network != null && network.isActiveNetworkMetered();
    }

    public static boolean shouldReduceVideoQuality(@NonNull final Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(
                context.getString(R.string.gold_mobile_data_saver_key), false)
                && isMetered(context);
    }

    public static boolean shouldUseAudioOnLowBattery(@NonNull final Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context).getBoolean(
                context.getString(R.string.gold_low_battery_audio_key), false)
                && isBatteryLow(context);
    }

    public static int recommendedDownloadThreads(@NonNull final Context context,
                                                 final int requested) {
        if (EnergySaver.isEnabled(context) || isBatteryLow(context)) {
            return Math.min(Math.max(1, requested), 2);
        }
        return Math.max(1, requested);
    }
}
