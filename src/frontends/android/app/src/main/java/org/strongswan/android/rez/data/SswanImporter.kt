/*
 * REZ VPN - Copyright (C) 2026 REZ
 *
 * This program is free software; you can redistribute it and/or modify it
 * under the terms of the GNU General Public License as published by the
 * Free Software Foundation; either version 2 of the License, or (at your
 * option) any later version.  See <http://www.fsf.org/copyleft/gpl.txt>.
 */
package org.strongswan.android.rez.data

import android.content.Context
import android.text.TextUtils
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.strongswan.android.data.ManagedVpnProfile
import org.strongswan.android.data.VpnProfile
import org.strongswan.android.data.VpnProfile.SelectedAppsHandling
import org.strongswan.android.data.VpnProfileSource
import org.strongswan.android.data.VpnType
import org.strongswan.android.data.VpnType.VpnTypeFeature
import org.strongswan.android.logic.TrustedCertificateManager
import org.strongswan.android.utils.Constants
import org.strongswan.android.utils.IPRangeSet
import org.strongswan.android.utils.Utils
import java.io.ByteArrayInputStream
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID

/**
 * Imports strongSwan .sswan profiles without the interactive import screen
 * (subscriptions).  Same parsing rules as strongSwan's VpnProfileImportActivity;
 * profiles that need a user certificate (PKCS#12 / keychain) can't be imported
 * this way.
 */
object SswanImporter {
    private const val TAG = "RezSswanImporter"

    class Parsed(val profile: VpnProfile, val json: JSONObject, val caCert: ByteArray?, val needsUserCert: Boolean)

    @Throws(JSONException::class)
    fun parse(obj: JSONObject): Parsed {
        val uuid = try {
            UUID.fromString(obj.getString("uuid"))
        } catch (e: IllegalArgumentException) {
            throw JSONException("Invalid value for uuid")
        }
        val profile = VpnProfile()
        var flags = 0
        profile.setUUID(uuid)
        profile.setName(obj.getString("name"))
        val type = VpnType.fromIdentifier(obj.getString("type")) ?: throw JSONException("Invalid value for type")
        profile.setVpnType(type)

        val remote = obj.getJSONObject("remote")
        profile.setGateway(remote.getString("addr"))
        profile.setPort(int(remote, "port", 1, 65535))
        profile.setRemoteId(str(remote, "id"))
        val cert = decode(str(remote, "cert"))
        if (!remote.optBoolean("certreq", true)) flags = flags or VpnProfile.FLAGS_SUPPRESS_CERT_REQS
        remote.optJSONObject("revocation")?.let { r ->
            if (!r.optBoolean("crl", true)) flags = flags or VpnProfile.FLAGS_DISABLE_CRL
            if (!r.optBoolean("ocsp", true)) flags = flags or VpnProfile.FLAGS_DISABLE_OCSP
            if (r.optBoolean("strict", false)) flags = flags or VpnProfile.FLAGS_STRICT_REVOCATION
        }
        val local = obj.optJSONObject("local")
        if (local != null) {
            profile.setLocalId(str(local, "id"))
            if (type.has(VpnTypeFeature.USER_PASS)) {
                profile.setUsername(str(local, "eap_id"))
                profile.setPassword(str(local, "shared_secret"))
            }
            if (type.has(VpnTypeFeature.CERTIFICATE) && local.optBoolean("rsa-pss", false)) {
                flags = flags or VpnProfile.FLAGS_RSA_PSS
            }
        }
        profile.setIkeProposal(proposal(obj, "ike-proposal", true))
        profile.setEspProposal(proposal(obj, "esp-proposal", false))
        profile.setDnsServers(addresses(obj, "dns-servers"))
        profile.setMTU(int(obj, "mtu", Constants.MTU_MIN, Constants.MTU_MAX))
        profile.setNATKeepAlive(int(obj, "nat-keepalive", Constants.NAT_KEEPALIVE_MIN, Constants.NAT_KEEPALIVE_MAX))
        if (obj.optBoolean("ipv6-transport", false)) flags = flags or VpnProfile.FLAGS_IPv6_TRANSPORT
        obj.optJSONObject("proxy")?.let { p ->
            profile.setProxyHost(p.optString("host"))
            profile.setProxyPort(int(p, "port", 1, 65535))
            profile.setProxyExclusions(flat(p, "exclusions"))
        }
        obj.optJSONObject("split-tunneling")?.let { split ->
            profile.setIncludedSubnets(subnets(split, "subnets"))
            profile.setExcludedSubnets(subnets(split, "excluded"))
            var st = 0
            if (split.optBoolean("block-ipv4")) st = st or VpnProfile.SPLIT_TUNNELING_BLOCK_IPV4
            if (split.optBoolean("block-ipv6")) st = st or VpnProfile.SPLIT_TUNNELING_BLOCK_IPV6
            profile.setSplitTunneling(if (st == 0) null else st)
        }
        val selected = flat(obj, "apps")
        val excluded = flat(obj, "excluded-apps")
        if (!TextUtils.isEmpty(selected)) {
            profile.setSelectedApps(selected)
            profile.setSelectedAppsHandling(SelectedAppsHandling.SELECTED_APPS_ONLY)
        } else if (!TextUtils.isEmpty(excluded)) {
            profile.setSelectedApps(excluded)
            profile.setSelectedAppsHandling(SelectedAppsHandling.SELECTED_APPS_EXCLUDE)
        }
        profile.setFlags(flags)
        return Parsed(profile, obj, cert, type.has(VpnTypeFeature.CERTIFICATE))
    }

    /**
     * Insert or update a parsed profile.  The password comes from the profile
     * itself, else [pagePassword] (subscription page), else the password
     * already saved for this profile.  Returns the profile's UUID.
     */
    fun save(context: Context, source: VpnProfileSource, parsed: Parsed, pagePassword: String?): String {
        val p = parsed.profile
        val existing = source.getVpnProfile(p.getUUID())
        if (existing is ManagedVpnProfile) throw IllegalStateException("managed profile")
        if (p.getVpnType().has(VpnTypeFeature.USER_PASS)) {
            if (TextUtils.isEmpty(p.getUsername())) p.setUsername(existing?.getUsername())
            if (TextUtils.isEmpty(p.getUsername())) throw JSONException("missing username (local.eap_id)")
            if (TextUtils.isEmpty(p.getPassword())) {
                p.setPassword(if (!TextUtils.isEmpty(pagePassword)) pagePassword else existing?.getPassword())
            }
        }
        if (parsed.caCert != null) {
            try {
                val cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(parsed.caCert)) as X509Certificate
                val store = KeyStore.getInstance("LocalCertificateStore")
                store.load(null, null)
                store.setCertificateEntry(null, cert)
                TrustedCertificateManager.getInstance().reset()
                p.setCertificateAlias(store.getCertificateAlias(cert))
            } catch (e: Exception) {
                Log.w(TAG, "CA certificate of ${p.getName()} not stored", e)
            }
        }
        if (existing != null) {
            p.setUUID(existing.getUUID())
            p.setDataSource(existing.getDataSource())
            source.updateVpnProfile(p)
        } else {
            source.insertProfile(p)
        }
        ProfileLocations.recordImport(context, p, parsed.json, null)
        return p.getUUID().toString()
    }

    /* ------------------------------------------------------------------ */

    private fun str(o: JSONObject, key: String): String? =
        if (!o.has(key) || o.isNull(key)) null else o.optString(key).ifEmpty { null }

    private fun int(o: JSONObject, key: String, min: Int, max: Int): Int? {
        val v = o.optInt(key)
        return if (v < min || v > max) null else v
    }

    private fun decode(s: String?): ByteArray? {
        if (s.isNullOrEmpty()) return null
        return try {
            Base64.decode(s, Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun proposal(o: JSONObject, key: String, ike: Boolean): String? {
        val v = str(o, key) ?: return null
        val valid = try {
            Utils.isProposalValid(ike, v)
        } catch (e: UnsatisfiedLinkError) {
            true
        }
        if (!valid) throw JSONException("Invalid value for $key")
        return v
    }

    private fun list(o: JSONObject, key: String): List<String> {
        val out = ArrayList<String>()
        val arr: JSONArray? = o.optJSONArray(key)
        if (arr != null) {
            for (i in 0 until arr.length()) out.add(arr.getString(i).replace(" ", ""))
        } else {
            val v = str(o, key)
            if (!v.isNullOrEmpty()) out.addAll(v.split(Regex("\\s+")).filter { it.isNotEmpty() })
        }
        return out
    }

    private fun flat(o: JSONObject, key: String): String? = list(o, key).takeIf { it.isNotEmpty() }?.joinToString(" ")

    private fun subnets(o: JSONObject, key: String): String? {
        val l = list(o, key)
        if (l.isEmpty()) return null
        return IPRangeSet.fromString(l.joinToString(" "))?.toString() ?: throw JSONException("Invalid value for split-tunneling.$key")
    }

    private fun addresses(o: JSONObject, key: String): String? {
        val l = list(o, key)
        if (l.isEmpty()) return null
        for (a in l) {
            try {
                Utils.parseInetAddress(a)
            } catch (e: Exception) {
                throw JSONException("Invalid value for $key")
            } catch (e: UnsatisfiedLinkError) {
                /* native library not loaded: skip the check */
            }
        }
        return l.joinToString(" ")
    }
}
