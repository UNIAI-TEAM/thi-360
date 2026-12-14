package vn.unicom.thi360.core.push

import java.util.UUID
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.network.generated.api.MyPushDevicesApi
import vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceRequest
import vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceResponse
import vn.unicom.thi360.core.network.safeApiCall
import vn.unicom.thi360.core.network.safeEmptyApiCall

interface PushDeviceGateway {
    suspend fun register(
        installationId: UUID,
        request: RegisterPushDeviceRequest,
    ): ApiResult<RegisterPushDeviceResponse>

    suspend fun unregister(
        installationId: UUID,
        registrationVersion: Int,
        sequence: Long,
    ): ApiResult<Unit>
}

class OpenApiPushDeviceGateway(
    private val api: MyPushDevicesApi,
) : PushDeviceGateway {

    override suspend fun register(
        installationId: UUID,
        request: RegisterPushDeviceRequest,
    ): ApiResult<RegisterPushDeviceResponse> = safeApiCall {
        api.registerMyPushDevice(
            installationId = installationId,
            registerPushDeviceRequest = request,
        )
    }

    override suspend fun unregister(
        installationId: UUID,
        registrationVersion: Int,
        sequence: Long,
    ): ApiResult<Unit> = safeEmptyApiCall {
        api.unregisterMyPushDevice(
            installationId = installationId,
            registrationVersion = registrationVersion,
            sequence = sequence,
        )
    }

    companion object {
        fun fromSessionStack(sessionStack: Thi360SessionStack): OpenApiPushDeviceGateway =
            OpenApiPushDeviceGateway(
                api = sessionStack.authenticatedService(MyPushDevicesApi::class.java),
            )
    }
}
