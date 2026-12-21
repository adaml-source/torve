package com.torve.data.debrid

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// --- Premiumize API response models ---

@Serializable
data class PmAccountResponse(
    val status: String = "",
    @SerialName("customer_id") val customerId: Long? = null,
    @SerialName("premium_until") val premiumUntil: Long? = null,
    @SerialName("limit_used") val limitUsed: Int = 0,
    val message: String? = null,
)

@Serializable
data class PmDeviceCodeResponse(
    @SerialName("device_code") val deviceCode: String = "",
    @SerialName("user_code") val userCode: String = "",
    @SerialName("verification_uri") val verificationUri: String? = null,
    @SerialName("verification_url") val verificationUrl: String? = null,
    val interval: Int = 5,
    @SerialName("expires_in") val expiresIn: Int = 600,
)

@Serializable
data class PmDeviceTokenResponse(
    @SerialName("access_token") val accessToken: String? = null,
    val error: String? = null,
    val message: String? = null,
)

@Serializable
data class PmCacheCheckResponse(
    val status: String = "",
    val response: List<Boolean> = emptyList(),
)

@Serializable
data class PmDirectDlResponse(
    val status: String = "",
    val content: List<PmDirectDlContent> = emptyList(),
)

@Serializable
data class PmDirectDlContent(
    val path: String = "",
    val size: Long = 0,
    val link: String = "",
    @SerialName("stream_link") val streamLink: String? = null,
    @SerialName("transcode_status") val transcodeStatus: String? = null,
)

// --- TorBox API response models ---

@Serializable
data class TbResponse<T>(
    val success: Boolean = false,
    val data: T? = null,
    val error: String? = null,
    val detail: String? = null,
)

@Serializable
data class TbUserData(
    val email: String? = null,
    val plan: Int = 0,
    @SerialName("premium_expires_at") val premiumExpiresAt: String? = null,
)

@Serializable
data class TbTorrentData(
    @SerialName("torrent_id") val id: Long = 0,
    val hash: String = "",
    val name: String = "",
)

@Serializable
data class TbWebDownloadData(
    @SerialName("webdownload_id") val id: Long = 0,
)

@Serializable
data class TbTorrentInfoData(
    val id: Long = 0,
    @SerialName("download_state") val downloadState: String = "",
    @SerialName("download_finished") val downloadFinished: Boolean = false,
    @SerialName("download_present") val downloadPresent: Boolean = false,
    val cached: Boolean = false,
    val files: List<TbFileInfo> = emptyList(),
)

@Serializable
data class TbFileInfo(
    val id: Long = 0,
    val name: String = "",
    val size: Long = 0,
)
