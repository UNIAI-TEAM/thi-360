package vn.unicom.thi360.feature.orders.data

import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.Thi360SessionStack
import vn.unicom.thi360.core.network.generated.api.AuthApi
import vn.unicom.thi360.core.network.generated.api.LearnerOrdersApi
import vn.unicom.thi360.core.network.generated.model.MeResponse
import vn.unicom.thi360.core.network.generated.model.OrderDetail
import vn.unicom.thi360.core.network.generated.model.PageResponseOrderSummary
import vn.unicom.thi360.core.network.safeApiCall

interface PaymentGateway {
    suspend fun fetchCurrentUser(): ApiResult<MeResponse>
    suspend fun listOrders(page: Int, size: Int = 20): ApiResult<PageResponseOrderSummary>
    suspend fun getOrder(orderCode: String): ApiResult<OrderDetail>
    suspend fun cancelOrder(orderCode: String, idempotencyKey: String): ApiResult<OrderDetail>
}

class OpenApiPaymentGateway(
    private val authApi: AuthApi,
    private val ordersApi: LearnerOrdersApi,
) : PaymentGateway {

    override suspend fun fetchCurrentUser(): ApiResult<MeResponse> =
        safeApiCall { authApi.me() }

    override suspend fun listOrders(page: Int, size: Int): ApiResult<PageResponseOrderSummary> =
        safeApiCall { ordersApi.listMyOrders(page = page, size = size) }

    override suspend fun getOrder(orderCode: String): ApiResult<OrderDetail> =
        safeApiCall { ordersApi.getMyOrder(orderCode) }

    override suspend fun cancelOrder(
        orderCode: String,
        idempotencyKey: String,
    ): ApiResult<OrderDetail> = safeApiCall {
        ordersApi.cancelMyOrder(code = orderCode, idempotencyKey = idempotencyKey)
    }

    companion object {
        fun fromSessionStack(stack: Thi360SessionStack): OpenApiPaymentGateway =
            OpenApiPaymentGateway(
                authApi = stack.authenticatedAuthApi,
                ordersApi = stack.authenticatedService(LearnerOrdersApi::class.java),
            )
    }
}
