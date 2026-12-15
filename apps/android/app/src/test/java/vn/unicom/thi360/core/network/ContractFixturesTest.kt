package vn.unicom.thi360.core.network

import java.io.File
import java.lang.reflect.ParameterizedType
import java.lang.reflect.WildcardType
import kotlin.coroutines.Continuation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Response
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.HEAD
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import vn.unicom.thi360.core.config.Environment
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.EmailCodeErrorResponse
import vn.unicom.thi360.core.network.generated.model.MobileTokenResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.storage.Tokens
import vn.unicom.thi360.testing.ContractFakeServer
import vn.unicom.thi360.testing.ContractFixtureIndex

class ContractFixturesTest {

    private lateinit var server: ContractFakeServer

    @Before
    fun setUp() {
        server = ContractFakeServer().start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private data class ResponseSchemaSpec(
        val schemaName: String,
        val isArray: Boolean,
    )

    private data class SpecOperation(
        val method: String,
        val path: String,
        val operationId: String,
        val responseSchemas: Map<Int, ResponseSchemaSpec?>,
    )

    private data class GeneratedEndpoint(
        val method: String,
        val path: String,
        val methodName: String,
        val responseType: java.lang.reflect.Type?,
    )

    private fun parseSpecOperations(): List<SpecOperation> {
        val specText = ContractFixtureLoader.openApiSpecFile().readText(Charsets.UTF_8)
        val specJson = Json.parseToJsonElement(specText).jsonObject
        val pathsObj = specJson["paths"]!!.jsonObject
        val httpMethods = setOf("get", "head", "post", "put", "patch", "delete")
        val ops = mutableListOf<SpecOperation>()

        for ((path, pathItemElement) in pathsObj) {
            val pathItem = pathItemElement.jsonObject
            for (httpMethod in httpMethods) {
                val opObj = pathItem[httpMethod]?.jsonObject ?: continue
                val opId = opObj["operationId"]?.jsonPrimitive?.content.orEmpty()
                val responsesObj = opObj["responses"]?.jsonObject ?: JsonObject(emptyMap())
                val schemas = linkedMapOf<Int, ResponseSchemaSpec?>()
                for ((codeStr, respEl) in responsesObj) {
                    val status = codeStr.toIntOrNull() ?: continue
                    val contentObj = respEl.jsonObject["content"]?.jsonObject
                    val mediaObj = (contentObj?.get("application/json") ?: contentObj?.get("*/*"))?.jsonObject
                    val schemaObj = mediaObj?.get("schema")?.jsonObject
                    val directRef = schemaObj?.get("\$ref")?.jsonPrimitive?.content
                    val arrayItemRef = if (schemaObj?.get("type")?.jsonPrimitive?.content == "array") {
                        schemaObj["items"]?.jsonObject?.get("\$ref")?.jsonPrimitive?.content
                    } else {
                        null
                    }
                    schemas[status] = when {
                        directRef != null -> ResponseSchemaSpec(directRef.substringAfterLast('/'), isArray = false)
                        arrayItemRef != null -> ResponseSchemaSpec(arrayItemRef.substringAfterLast('/'), isArray = true)
                        else -> null
                    }
                }
                ops += SpecOperation(
                    method = httpMethod.uppercase(),
                    path = path,
                    operationId = opId,
                    responseSchemas = schemas,
                )
            }
        }
        return ops
    }

    private fun discoverGeneratedEndpoints(): List<GeneratedEndpoint> {
        val generatedApiDir = listOf(
            File("build/generated/openapi/src/main/kotlin/vn/unicom/thi360/core/network/generated/api"),
            File("app/build/generated/openapi/src/main/kotlin/vn/unicom/thi360/core/network/generated/api"),
        ).firstOrNull { it.isDirectory }
            ?: error("Generated OpenAPI api directory not found")

        val apiClasses = generatedApiDir.listFiles { f -> f.isFile && f.extension == "kt" }
            .orEmpty()
            .map { file ->
                val className = "vn.unicom.thi360.core.network.generated.api.${file.nameWithoutExtension}"
                Class.forName(className)
            }

        val endpoints = mutableListOf<GeneratedEndpoint>()
        for (apiClass in apiClasses) {
            for (method in apiClass.declaredMethods) {
                val httpInfo: Pair<String, String>? = when {
                    method.isAnnotationPresent(HEAD::class.java) -> "HEAD" to method.getAnnotation(HEAD::class.java)!!.value
                    method.isAnnotationPresent(GET::class.java) -> "GET" to method.getAnnotation(GET::class.java)!!.value
                    method.isAnnotationPresent(POST::class.java) -> "POST" to method.getAnnotation(POST::class.java)!!.value
                    method.isAnnotationPresent(PUT::class.java) -> "PUT" to method.getAnnotation(PUT::class.java)!!.value
                    method.isAnnotationPresent(PATCH::class.java) -> "PATCH" to method.getAnnotation(PATCH::class.java)!!.value
                    method.isAnnotationPresent(DELETE::class.java) -> "DELETE" to method.getAnnotation(DELETE::class.java)!!.value
                    else -> null
                }
                if (httpInfo != null) {
                    val normalizedPath = if (httpInfo.second.startsWith("/")) httpInfo.second else "/${httpInfo.second}"
                    endpoints += GeneratedEndpoint(
                        method = httpInfo.first,
                        path = normalizedPath,
                        methodName = method.name,
                        responseType = extractSuspendResponseBodyType(method),
                    )
                }
            }
        }
        return endpoints
    }

    private fun extractSuspendResponseBodyType(method: java.lang.reflect.Method): java.lang.reflect.Type? {
        val lastParam = method.genericParameterTypes.lastOrNull() as? ParameterizedType ?: return null
        if (lastParam.rawType != Continuation::class.java) return null
        val contArg = unwrapWildcard(lastParam.actualTypeArguments.firstOrNull()) as? ParameterizedType ?: return null
        if (contArg.rawType != Response::class.java) return null
        return unwrapWildcard(contArg.actualTypeArguments.firstOrNull())
    }

    private fun unwrapWildcard(type: java.lang.reflect.Type?): java.lang.reflect.Type? = when (type) {
        is WildcardType -> type.lowerBounds.firstOrNull() ?: type.upperBounds.firstOrNull()
        else -> type
    }

    @Test
    fun generatedClientCoversEveryContractPath() {
        val specOps = parseSpecOperations()
        val specPaths = specOps.map { it.path }.toSet()
        val phase1Paths = setOf(
            "/api/v1/auth/change-password",
            "/api/v1/auth/mobile/login",
            "/api/v1/auth/mobile/logout",
            "/api/v1/auth/mobile/refresh",
            "/api/v1/auth/mobile/register/verify",
            "/api/v1/auth/password/forgot",
            "/api/v1/auth/password/reset",
            "/api/v1/auth/register",
            "/api/v1/auth/register/resend",
            "/api/v1/me",
            "/api/v1/me/profile",
        )
        for (requiredPath in phase1Paths) {
            assertTrue("Phase-1 contract path missing from OpenAPI spec: $requiredPath", requiredPath in specPaths)
        }

        val generatedEndpoints = discoverGeneratedEndpoints()
        val generatedPairs = generatedEndpoints.map { it.method to it.path }.toSet()
        for (op in specOps) {
            assertTrue(
                "Generated client missing operation ${op.method} ${op.path} (${op.operationId})",
                (op.method to op.path) in generatedPairs,
            )
        }
    }

    private fun validateIndexCoverage(
        entries: List<vn.unicom.thi360.testing.IndexedFixtureEntry>,
        folderFiles: Set<String>,
        specOps: List<SpecOperation>,
    ): List<String> {
        val violations = mutableListOf<String>()
        val specByMethodPath = specOps.associateBy { it.method to it.path }
        val specByOpId = specOps.filter { it.operationId.isNotBlank() }.associateBy { it.operationId }
        val indexedFiles = entries.map { it.fileName }.toSet()

        val missingFromIndex = (folderFiles - indexedFiles).sorted()
        for (file in missingFromIndex) {
            violations += "Fixture present on disk but missing from index.json: $file"
        }
        val missingOnDisk = (indexedFiles - folderFiles).sorted()
        for (file in missingOnDisk) {
            violations += "Fixture listed in index.json but missing on disk: $file"
        }
        for (entry in entries) {
            val opMatches = (entry.method to entry.path) in specByMethodPath &&
                (entry.operationId.isBlank() || entry.operationId in specByOpId)
            if (!opMatches) {
                violations += "index.json entry ${entry.fileName} points to unknown operation ${entry.method} ${entry.path} (${entry.operationId})"
            }
        }
        return violations
    }

    @Test
    fun indexCoversFolder() {
        val indexFile = ContractFixtureIndex.indexFile()
        assertTrue(
            "Missing contracts/mobile/api/index.json: ${indexFile.canonicalPath}",
            indexFile.isFile,
        )
        val specOps = parseSpecOperations()
        val entries = ContractFixtureIndex.loadAll()
        assertTrue("index.json must contain fixture entries", entries.isNotEmpty())

        val folderFiles = buildSet {
            ContractFixtureLoader.apiFixtureFiles()
                .filter { it.name != "index.json" }
                .forEach { add("api/${it.name}") }
            ContractFixtureLoader.authFixtureFiles()
                .forEach { add("auth/${it.name}") }
        }

        val violations = validateIndexCoverage(entries, folderFiles, specOps)
        assertTrue(violations.joinToString("\n"), violations.isEmpty())

        val orphanViolations = validateIndexCoverage(entries, folderFiles + "api/orphan-fixture.json", specOps)
        assertTrue(
            "Orphan file must fail coverage validation naming the file",
            orphanViolations.any { it.contains("api/orphan-fixture.json") },
        )

        val badOpEntry = entries.first().copy(
            fileName = "api/ghost-operation-200.json",
            operationId = "nonExistentOperationId",
            path = "/api/v1/does-not-exist",
        )
        val unknownOpViolations = validateIndexCoverage(
            entries + badOpEntry,
            folderFiles + badOpEntry.fileName,
            specOps,
        )
        assertTrue(
            "Unknown operation must fail coverage validation naming the file",
            unknownOpViolations.any { it.contains("api/ghost-operation-200.json") },
        )
    }

    @Test
    fun everyIndexedFixtureDecodes() {
        val indexFile = ContractFixtureIndex.indexFile()
        assertTrue(
            "Missing contracts/mobile/api/index.json: ${indexFile.canonicalPath}",
            indexFile.isFile,
        )

        val generatedJson = Serializer.kotlinxSerializationJson
        val authFixtures = ContractFixtureLoader.authFixtureFiles()
        assertTrue("Expected at least 15 auth fixtures, found ${authFixtures.size}", authFixtures.size >= 15)
        for (file in authFixtures) {
            val body = file.readText(Charsets.UTF_8)
            when {
                file.name.contains("-200") || file.name.contains("-201") -> {
                    val parsed = generatedJson.decodeFromString(MobileTokenResponse.serializer(), body)
                    assertTrue(parsed.accessToken.isNotBlank())
                    assertTrue(parsed.refreshToken.isNotBlank())
                    assertTrue(parsed.refreshExpiresIn > 0)
                }

                file.name.contains("email-code") -> {
                    val parsed = generatedJson.decodeFromString(EmailCodeErrorResponse.serializer(), body)
                    assertTrue(parsed.code.isNotBlank())
                    assertNotNull(ApiErrorParser.parse(body))
                }

                else -> {
                    val parsed = ApiErrorParser.parse(body)
                    assertNotNull("Failed to parse auth error fixture ${file.name}", parsed)
                    assertTrue(parsed!!.code.isNotBlank())
                }
            }
        }

        val specOps = parseSpecOperations()
        val specByMethodPath = specOps.associateBy { it.method to it.path }
        val generatedByMethodPath = discoverGeneratedEndpoints().associateBy { it.method to it.path }
        val entries = ContractFixtureIndex.loadAll()
        assertTrue("Expected at least 200 indexed contract fixtures", entries.size >= 200)
        val states = entries.filter { it.operationId == "getMySupportIntakeState" }
        assertEquals(3, states.size)
        assertEquals(setOf(200 to "approved", 200 to "closed", 401 to "unauthenticated"),
            states.map { it.statusCode to it.variant }.toSet())
        assertEquals(
            setOf("createSupportTicket",
                "getMySupportIntakeState",
                "listMySupportTickets",
                "getMySupportTicket",
                "listMySupportReceipts",
                "getMySupportReceipt",
                "addMySupportMessage",
                "listMySupportMessages",
                "getMySupportMessageReceipt",
                "listMySupportSources",
                "putMySupportUpload",
                "getMySupportUpload",
                "removeMySupportUpload",
                "headMySupportFile",
                "getMySupportFile"),
            entries.filter { it.path.startsWith("/api/v1/me/support/") }.map { it.operationId }.toSet(),
        )

        for (entry in entries) {
            assertTrue("Indexed fixture file missing on disk: ${entry.fileName}", entry.file.isFile)
            val body = entry.file.readText(Charsets.UTF_8)
            if (entry.statusCode in 200..299) {
                if (body.isBlank()) continue
                val serializer: KSerializer<Any> = resolveSuccessSerializer(
                    entry = entry,
                    specOp = specByMethodPath[entry.method to entry.path],
                    endpoint = generatedByMethodPath[entry.method to entry.path],
                )
                val decoded = generatedJson.decodeFromString(serializer, body)
                assertNotNull("Failed to decode ${entry.fileName} with generated model", decoded)
                if (entry.operationId == "getMySupportIntakeState") {
                    val state = decoded as vn.unicom.thi360.core.network.generated.model.SupportIntakeState
                    assertEquals(entry.variant == "approved", state.intakeAllowed)
                }
            } else {
                val parsed = ApiErrorParser.parse(body)
                assertNotNull("Failed to parse error fixture ${entry.fileName} as ApiError", parsed)
                assertTrue("Blank error code in ${entry.fileName}", parsed!!.code.isNotBlank())
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun resolveSuccessSerializer(
        entry: vn.unicom.thi360.testing.IndexedFixtureEntry,
        specOp: SpecOperation?,
        endpoint: GeneratedEndpoint?,
    ): KSerializer<Any> {
        val modelPkg = "vn.unicom.thi360.core.network.generated.model"
        val explicitSchema = entry.schema?.let { ResponseSchemaSpec(it, isArray = false) }
        val schemaSpec = explicitSchema ?: specOp?.responseSchemas?.get(entry.statusCode)
        if (schemaSpec != null && schemaSpec.schemaName.isNotBlank()) {
            val candidate = runCatching { Class.forName("$modelPkg.${schemaSpec.schemaName}") }.getOrNull()
            if (candidate != null) {
                val elementSerializer = Serializer.kotlinxSerializationJson.serializersModule.serializer(candidate)
                return if (schemaSpec.isArray) {
                    ListSerializer(elementSerializer) as KSerializer<Any>
                } else {
                    elementSerializer
                }
            }
        }
        val responseType = endpoint?.responseType
            ?: error("Cannot resolve generated response model for ${entry.fileName} (${entry.method} ${entry.path})")
        return Serializer.kotlinxSerializationJson.serializersModule.serializer(responseType)
    }

    @Test
    fun generatedEvidenceApiPreservesSelectedBytesAndMediaInBothDirections() = runTest {
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = InMemoryTokenStore(Tokens("fixture-access", "fixture-refresh", 300, 3600, false)),
            localeProvider = { AppLocale.VI },
            logger = object : AppLogger {
                override fun debug(tag: String, message: String) = Unit
                override fun warn(tag: String, message: String) = Unit
            },
        )
        val api = stack.supportEvidenceApi(stack.authenticatedOkHttpClient)
        for ((ext, media) in mapOf("png" to "image/png", "jpeg" to "image/jpeg", "pdf" to "application/pdf")) {
            val selected = File(ContractFixtureLoader.openApiSpecFile().parentFile, "evidence/sample.$ext")
            val bytes = selected.readBytes()
            val upload = "/api/v1/me/support/uploads/native/$ext"
            server.respondApiFixture("PUT", upload, 200, "evidence-putMySupportUpload-200.json")
            val uploaded = api.putMySupportUpload("native", ext, selected)
            assertEquals(200, uploaded.code())
            val sent = checkNotNull(server.lastRequest("PUT", upload))
            assertEquals(media, sent.getHeader("Content-Type"))
            assertArrayEquals(bytes, sent.body.readByteArray())
            val id = checkNotNull(uploaded.body()).fileId
            val path = "/api/v1/me/support/files/$id/content"
            server.respond("GET", path) {
                okhttp3.mockwebserver.MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", media).setBody(okio.Buffer().write(bytes))
            }
            val downloaded = api.getMySupportFile(id)
            assertEquals(200, downloaded.code())
            assertEquals(media, downloaded.headers()["Content-Type"])
            checkNotNull(downloaded.body()).use { assertArrayEquals(bytes, it.bytes()) }
            assertNotNull(server.lastRequest("GET", path))
            server.respondEmpty("HEAD", path, 200, mapOf("Content-Type" to media, "Content-Length" to bytes.size.toString()))
            val head = api.headMySupportFile(id)
            assertEquals(200, head.code())
            assertEquals(bytes.size.toString(), head.headers()["Content-Length"])
            assertNotNull(server.lastRequest("HEAD", path))
        }
        server.respondApiFixture("PUT", "/api/v1/me/support/uploads/native/unsupported", 415,
            "evidence-putMySupportUpload-415-unsupported-type.json")
        val rejected = api.putMySupportUpload("native", "unsupported",
            File(ContractFixtureLoader.openApiSpecFile().parentFile, "evidence/sample.png"))
        assertEquals(415, rejected.code())
        val error = checkNotNull(rejected.errorBody()).use {
            Serializer.kotlinxSerializationJson.decodeFromString<vn.unicom.thi360.core.network.generated.model.ApiError>(it.string())
        }
        assertEquals("FILE_FORMAT", error.code)
    }

    @Test
    fun generatedApisSendAcceptLanguageAndBearerHeadersAgainstContractFixtures() = runTest {
        var locale = AppLocale.VI
        val store = InMemoryTokenStore(
            Tokens(
                accessToken = "bearer-token-123",
                refreshToken = "refresh-token-456",
                accessExpiresIn = 300,
                refreshExpiresIn = 604800,
                mustChangePassword = false,
                username = "student.demo",
            ),
        )
        val noOpLogger = object : AppLogger {
            override fun debug(tag: String, message: String) = Unit
            override fun warn(tag: String, message: String) = Unit
        }
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = store,
            localeProvider = { locale },
            logger = noOpLogger,
        )

        server.respondAuthFixture("POST", "/api/v1/auth/mobile/login", 200, "login-200.json")
        server.respondApiFixture("GET", "/api/v1/me", 200, "me-200.json")
        server.respondApiFixture("GET", "/api/v1/me/profile", 200, "me-profile-200.json")

        stack.sessionManager.login("student.demo", "SecretPass1!")
        val loginReq = server.requests("POST", "/api/v1/auth/mobile/login").single()
        assertEquals("vi", loginReq.getHeader("Accept-Language"))
        assertFalse("Public login must not attach Authorization header", loginReq.getHeader("Authorization") != null)

        locale = AppLocale.EN
        val meResp = stack.authenticatedAuthApi.me()
        assertTrue(meResp.isSuccessful)
        assertEquals("student.demo", meResp.body()?.username)
        val meReq = server.lastRequest("GET", "/api/v1/me")!!
        assertEquals("en", meReq.getHeader("Accept-Language"))
        assertEquals("Bearer fixture-access-token", meReq.getHeader("Authorization"))

        val profileResp = stack.profileApi.getMyProfile()
        assertTrue(profileResp.isSuccessful)
        assertEquals("student.demo@thi360.vn", profileResp.body()?.email)
        val profileReq = server.requests("GET", "/api/v1/me/profile").single()
        assertEquals("en", profileReq.getHeader("Accept-Language"))
        assertEquals("Bearer fixture-access-token", profileReq.getHeader("Authorization"))
    }

    @Test
    fun recoveryGatewayMatchesRegistrationOtpAndPasswordContractFixtures() = runTest {
        var locale = AppLocale.EN
        val store = InMemoryTokenStore(
            Tokens(
                accessToken = "bearer-change-pw",
                refreshToken = "refresh-change-pw",
                accessExpiresIn = 300,
                refreshExpiresIn = 604800,
                mustChangePassword = false,
                username = "student.demo",
            ),
        )
        val noOpLogger = object : AppLogger {
            override fun debug(tag: String, message: String) = Unit
            override fun warn(tag: String, message: String) = Unit
        }
        val stack = Thi360ApiFactory.createSessionStack(
            baseUrl = server.url("/"),
            environment = Environment.DEV,
            tokenStore = store,
            localeProvider = { locale },
            logger = noOpLogger,
        )
        val gateway = vn.unicom.thi360.feature.recovery.OpenApiRecoveryGateway(
            publicAuthApi = stack.publicAuthApi,
            authenticatedAuthApi = stack.authenticatedAuthApi,
        )

        server.respondApiFixture("POST", "/api/v1/auth/register", 200, "register-200.json")
        server.respondApiFixture("POST", "/api/v1/auth/register/resend", 429, "register-resend-429-rate-limited.json")
        server.respondSequence(
            "POST",
            "/api/v1/auth/mobile/register/verify",
            { ContractFakeServer.authFixtureResponse(422, "register-verify-422-email-code-invalid.json") },
            { ContractFakeServer.authFixtureResponse(201, "register-verify-201.json") },
        )
        server.respondApiFixture("POST", "/api/v1/auth/password/forgot", 202, "password-forgot-202.json")
        server.respondApiFixture("POST", "/api/v1/auth/password/reset", 422, "password-reset-422-reset-token-invalid.json")
        server.respondApiFixture("POST", "/api/v1/auth/change-password", 400, "change-password-400-wrong-old-password.json")

        val start = gateway.startRegistration("Nguyen Van An", "student.demo", "student.demo@thi360.vn", "Pass1234!", "2026-11-26")
        assertTrue(start is ApiResult.Success)
        val startData = (start as ApiResult.Success).data
        assertEquals(60L, startData.resendAfterSeconds)
        val regReq = server.requests("POST", "/api/v1/auth/register").single()
        assertEquals("en", regReq.getHeader("Accept-Language"))
        assertFalse(regReq.getHeader("Authorization") != null)

        val resend429 = gateway.resendRegistrationCode(startData.registrationId) as ApiResult.HttpFailure
        assertEquals(429, resend429.statusCode)
        assertEquals(60L, resend429.error?.retryAfter)

        val verifyInvalid = gateway.verifyRegistration(startData.registrationId, "000000", "student.demo") as ApiResult.HttpFailure
        assertEquals(422, verifyInvalid.statusCode)
        assertEquals("EMAIL_CODE_INVALID", verifyInvalid.error?.code)
        assertEquals(4, verifyInvalid.error?.remainingAttempts)

        val verifyOk = gateway.verifyRegistration(startData.registrationId, "123456", "student.demo") as ApiResult.Success
        assertEquals("fixture-access-token", verifyOk.data.accessToken)

        val forgotOk = gateway.forgotPassword("student.demo@thi360.vn")
        assertTrue(forgotOk is ApiResult.Success)

        val resetInvalid = gateway.resetPassword("expired", "NewPass1!") as ApiResult.HttpFailure
        assertEquals("RESET_TOKEN_INVALID", resetInvalid.error?.code)

        val changeWrong = gateway.changePassword("Wrong1!", "NewPass1!") as ApiResult.HttpFailure
        assertEquals("WRONG_OLD_PASSWORD", changeWrong.error?.code)
        val changeReq = server.requests("POST", "/api/v1/auth/change-password").single()
        assertEquals("Bearer bearer-change-pw", changeReq.getHeader("Authorization"))

        val appearanceRaw = ContractFixtureLoader.readAppearanceFixture("tokens-thi360-green.json")
        val appearanceParsed = vn.unicom.thi360.core.appearance.AppearanceTokensParser.parse(appearanceRaw)
        assertNotNull("Appearance contract fixture must parse cleanly", appearanceParsed)
        assertEquals(vn.unicom.thi360.core.theme.BrandPalette.Default, appearanceParsed!!.palette)
    }

    @Test
    fun essayPreliminaryAppealAndNotificationFixturesDecodeCleanly() {
        val json = Serializer.kotlinxSerializationJson

        val notifListEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "listMyNotifications" && it.statusCode == 200 && it.variant.isEmpty() }
        val notifPage = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView.serializer(),
            notifListEntry.file.readText(Charsets.UTF_8),
        )
        assertEquals(4, notifPage.items.size)

        val emptyNotifEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "listMyNotifications" && it.statusCode == 200 && it.variant == "empty" }
        val emptyNotifPage = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView.serializer(),
            emptyNotifEntry.file.readText(Charsets.UTF_8),
        )
        assertEquals(0, emptyNotifPage.items.size)
        assertEquals(
            setOf(
                vn.unicom.thi360.feature.notifications.NotificationItem.SystemKind.ESSAY_GRADED,
                vn.unicom.thi360.feature.notifications.NotificationItem.SystemKind.ESSAY_REGRADED,
                vn.unicom.thi360.feature.notifications.NotificationItem.SystemKind.APPEAL_APPROVED,
                vn.unicom.thi360.feature.notifications.NotificationItem.SystemKind.APPEAL_REJECTED,
            ),
            notifPage.items.map { (it as vn.unicom.thi360.feature.notifications.NotificationItem.System).kind }.toSet(),
        )

        val unreadEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "getMyUnreadNotificationCount" && it.statusCode == 200 && it.variant.isEmpty() }
        val unread = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.UnreadNotificationCountResponse.serializer(),
            unreadEntry.file.readText(Charsets.UTF_8),
        )
        assertEquals(4L, unread.count)

        val unreadWithAnnEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "getMyUnreadNotificationCount" && it.statusCode == 200 && it.variant == "with-announcement" }
        val unreadWithAnn = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.UnreadNotificationCountResponse.serializer(),
            unreadWithAnnEntry.file.readText(Charsets.UTF_8),
        )
        assertEquals(5L, unreadWithAnn.count)

        val withAnnEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "listMyNotifications" && it.statusCode == 200 && it.variant == "with-announcement" }
        val withAnnPage = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.PageResponseStudentNotificationView.serializer(),
            withAnnEntry.file.readText(Charsets.UTF_8),
        )
        assertEquals(5, withAnnPage.items.size)
        val announcementInPage = withAnnPage.items.filterIsInstance<vn.unicom.thi360.feature.notifications.NotificationItem.Announcement>().single()
        assertEquals("BCA-MINI-01", announcementInPage.link?.code)
        assertEquals(
            vn.unicom.thi360.core.network.generated.model.AnnouncementNotificationLink.Type.EXAM,
            announcementInPage.link?.type,
        )

        val getAnnEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "getMyNotification" && it.statusCode == 200 && it.variant == "announcement" }
        val getAnn = json.decodeFromString(
            vn.unicom.thi360.feature.notifications.NotificationItem.serializer(),
            getAnnEntry.file.readText(Charsets.UTF_8),
        )
        assertTrue(getAnn is vn.unicom.thi360.feature.notifications.NotificationItem.Announcement)

        val getSysEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "getMyNotification" && it.statusCode == 200 && it.variant == "system" }
        val getSys = json.decodeFromString(
            vn.unicom.thi360.feature.notifications.NotificationItem.serializer(),
            getSysEntry.file.readText(Charsets.UTF_8),
        ) as vn.unicom.thi360.feature.notifications.NotificationItem.System
        assertEquals(vn.unicom.thi360.feature.notifications.NotificationItem.SystemKind.ESSAY_GRADED, getSys.kind)

        val pushPutEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "registerMyPushDevice" && it.statusCode == 200 }
        val pushPut = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.RegisterPushDeviceResponse.serializer(),
            pushPutEntry.file.readText(Charsets.UTF_8),
        )
        assertTrue(pushPut.registrationVersion >= 1)

        val pushStaleEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "registerMyPushDevice" && it.statusCode == 409 }
        val pushStaleErr = ApiErrorParser.parse(pushStaleEntry.file.readText(Charsets.UTF_8))
        assertEquals("PUSH_DEVICE_STALE", pushStaleErr?.code)

        val prelimEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "getResult" && it.statusCode == 200 && it.variant == "preliminary" }
        val prelimResult = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.AttemptResultResponse.serializer(),
            prelimEntry.file.readText(Charsets.UTF_8),
        )
        val preliminary = requireNotNull(prelimResult.preliminary)
        assertEquals(1, preliminary.items?.size)
        assertEquals(
            0,
            java.math.BigDecimal("0.0417").compareTo(preliminary.items!!.first().criteria!!.first().max),
        )

        val appealResultEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "getResult" && it.statusCode == 200 && it.variant == "appeal" }
        val appealResult = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.AttemptResultResponse.serializer(),
            appealResultEntry.file.readText(Charsets.UTF_8),
        )
        assertEquals(true, appealResult.appeal?.canSubmit)
        assertEquals(3, appealResult.appeal?.remaining)

        val appealSubmitEntry = ContractFixtureIndex.find("submitAttemptAppeal", 200, null)
        val appealView = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.AppealView.serializer(),
            appealSubmitEntry.file.readText(Charsets.UTF_8),
        )
        assertEquals("SUBMITTED", appealView.state)

        val rubricUnitEntry = ContractFixtureIndex.loadAll()
            .first { it.operationId == "getReview" && it.statusCode == 200 && it.variant == "essay-rubric-unit" }
        val rubricUnitReview = json.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.AttemptReviewResponse.serializer(),
            rubricUnitEntry.file.readText(Charsets.UTF_8),
        )
        val essayCriteria = rubricUnitReview.items.orEmpty()
            .first { it.questionType == vn.unicom.thi360.core.network.generated.model.AttemptReviewItem.QuestionType.ESSAY }
            .essayFeedback?.criteria.orEmpty()
        assertEquals(2, essayCriteria.size)
        assertEquals(0, java.math.BigDecimal("0.0417").compareTo(essayCriteria[0].max))
        assertEquals(0, java.math.BigDecimal("0.0833").compareTo(essayCriteria[1].max))
    }

    @Test
    fun multiLineAndLegacySingleLineOrderFixturesDecodeWithAndWithoutOptionalFields() {
        val generatedJson = Serializer.kotlinxSerializationJson

        val multiListRaw = ContractFixtureLoader.readApiFixture("orders-list-200-multi-line.json")
        val multiList = generatedJson.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.PageResponseOrderSummary.serializer(),
            multiListRaw,
        )
        assertEquals(1, multiList.items.size)
        assertEquals("Đề A +2", multiList.items.first().productName)
        assertEquals(3, multiList.items.first().lineCount)

        val singleListObj = Json.parseToJsonElement(ContractFixtureLoader.readApiFixture("orders-list-200.json")).jsonObject
        val strippedItems = singleListObj["items"]!!.let { el ->
            kotlinx.serialization.json.JsonArray(
                (el as kotlinx.serialization.json.JsonArray).map { item ->
                    JsonObject(item.jsonObject - "lineCount")
                },
            )
        }
        val legacyListNoLineCount = generatedJson.decodeFromString(
            vn.unicom.thi360.core.network.generated.model.PageResponseOrderSummary.serializer(),
            JsonObject(singleListObj + ("items" to strippedItems)).toString(),
        )
        assertEquals(null, legacyListNoLineCount.items.first().lineCount)

        for (fixture in listOf(
            "orders-detail-200-multi-line.json",
            "orders-detail-200-multi-line-mixed.json",
            "orders-cancel-200-multi-line.json",
        )) {
            val detail = generatedJson.decodeFromString(
                vn.unicom.thi360.core.network.generated.model.OrderDetail.serializer(),
                ContractFixtureLoader.readApiFixture(fixture),
            )
            assertEquals("Expected 3 lines in $fixture", 3, detail.lines?.size)
        }

        for (legacyFixture in listOf(
            "orders-detail-200-fulfilled.json",
            "orders-detail-200-pending-payment.json",
            "orders-detail-200-free-voucher.json",
            "orders-detail-200-paid.json",
        )) {
            val raw = ContractFixtureLoader.readApiFixture(legacyFixture)
            val withLines = generatedJson.decodeFromString(
                vn.unicom.thi360.core.network.generated.model.OrderDetail.serializer(),
                raw,
            )
            assertEquals("Expected 1 line in $legacyFixture", 1, withLines.lines?.size)
            val withoutLinesRaw = JsonObject(Json.parseToJsonElement(raw).jsonObject - "lines").toString()
            val withoutLines = generatedJson.decodeFromString(
                vn.unicom.thi360.core.network.generated.model.OrderDetail.serializer(),
                withoutLinesRaw,
            )
            assertEquals(null, withoutLines.lines)
            assertEquals(withLines.code, withoutLines.code)
        }
    }

    @Test
    fun realtimeStreamAndReadAllExpectedPrincipalContractAndErrorFixturesDecodeCleanly() {
        val generatedEndpoints = discoverGeneratedEndpoints()
        assertTrue(
            "Generated client must include GET /api/v1/me/events (streamMyEvents)",
            generatedEndpoints.any { it.method == "GET" && it.path == "/api/v1/me/events" },
        )

        val readAllMethod = vn.unicom.thi360.core.network.generated.api.MyNotificationsApi::class.java
            .declaredMethods
            .firstOrNull { it.name == "markAllMyNotificationsRead" }
        assertNotNull("MyNotificationsApi.markAllMyNotificationsRead must be generated", readAllMethod)
        val queryParamNames = readAllMethod!!.parameterAnnotations
            .flatMap { it.filterIsInstance<retrofit2.http.Query>() }
            .map { it.value }
            .toSet()
        assertTrue("markAllMyNotificationsRead must declare supports query param", "supports" in queryParamNames)
        assertTrue(
            "markAllMyNotificationsRead must declare expectedPrincipal query param",
            "expectedPrincipal" in queryParamNames,
        )

        val entries = ContractFixtureIndex.loadAll()
        val meEvents401 = entries.first { it.operationId == "streamMyEvents" && it.statusCode == 401 }
        val meEvents403 = entries.first { it.operationId == "streamMyEvents" && it.statusCode == 403 }
        val readAll409 = entries.first { it.operationId == "markAllMyNotificationsRead" && it.statusCode == 409 }

        val err401 = ApiErrorParser.parse(meEvents401.file.readText(Charsets.UTF_8))
        val err403 = ApiErrorParser.parse(meEvents403.file.readText(Charsets.UTF_8))
        val err409 = ApiErrorParser.parse(readAll409.file.readText(Charsets.UTF_8))

        assertNotNull(err401)
        assertTrue(err401!!.code.isNotBlank())
        assertNotNull(err403)
        assertTrue(err403!!.code.isNotBlank())
        assertEquals("PRINCIPAL_MISMATCH", err409?.code)
    }
}
