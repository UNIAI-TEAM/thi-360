package vn.unicom.thi360.core.network

import java.io.DataInputStream
import java.io.File
import java.lang.reflect.Type
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import retrofit2.Converter
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import vn.unicom.thi360.core.network.generated.api.EvidenceControllerApi
import vn.unicom.thi360.core.network.generated.infrastructure.ApiClient
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer

fun Thi360SessionStack.supportEvidenceApi(callFactory: okhttp3.Call.Factory): EvidenceControllerApi = ApiClient(
    baseUrl = baseUrl,
    callFactory = callFactory,
    converterFactories = listOf(
        EvidenceUploadConverter,
        Serializer.kotlinxSerializationJson.asConverterFactory("application/json".toMediaType()),
    ),
).createService(EvidenceControllerApi::class.java)

// Retrofit's generated raw PUT accepts File; its default JSON converter cannot stream that body.
private object EvidenceUploadConverter : Converter.Factory() {
    override fun requestBodyConverter(
        type: Type,
        parameterAnnotations: Array<out Annotation>,
        methodAnnotations: Array<out Annotation>,
        retrofit: Retrofit,
    ): Converter<*, RequestBody>? {
        if (type != File::class.java) return null
        return Converter<File, RequestBody> { file ->
            val prefix = ByteArray(8)
            DataInputStream(file.inputStream()).use { it.readFully(prefix) }
            val media = when {
                prefix.contentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10)) -> "image/png"
                prefix[0] == 0xff.toByte() && prefix[1] == 0xd8.toByte() && prefix[2] == 0xff.toByte() -> "image/jpeg"
                prefix.toString(Charsets.US_ASCII).startsWith("%PDF-") -> "application/pdf"
                else -> throw java.io.IOException("Unsupported evidence format")
            }
            file.asRequestBody(media.toMediaType())
        }
    }
}
