package vn.unicom.thi360.core.network

import vn.unicom.thi360.BuildConfig

data class AppBuildInfo(
    val build: Long,
    val version: String,
) {
    companion object {
        fun fromBuildConfig(): AppBuildInfo = AppBuildInfo(
            build = BuildConfig.VERSION_CODE.toLong(),
            version = BuildConfig.VERSION_NAME,
        )
    }
}
