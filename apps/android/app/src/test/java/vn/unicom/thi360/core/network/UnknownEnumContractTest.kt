package vn.unicom.thi360.core.network

import java.io.File
import java.io.IOException
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType
import kotlin.coroutines.Continuation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
import vn.unicom.thi360.core.preferences.AppLocale

class UnknownEnumContractTest {

    private data class ResponseRootBinding(
        val schemaName: String,
        val isArray: Boolean,
        val method: String,
        val path: String,
        val status: Int,
        val kotlinType: Type,
    )

    private sealed interface PathStep {
        data class Property(val name: String) : PathStep
        data object ArrayItem : PathStep
        data object MapEntry : PathStep
        data class Variant(val discriminatorProperty: String, val discriminatorValue: String, val targetSchema: String) : PathStep
    }

    private data class EnumSite(
        val declKey: String,
        val rootSchema: String,
        val steps: List<PathStep>,
    )

    @Test
    fun everyResponseEnumInMobileOpenApiDecodesUnknownValueWithoutFailing() {
        val specJson = Json.parseToJsonElement(
            ContractFixtureLoader.openApiSpecFile().readText(Charsets.UTF_8),
        ).jsonObject
        val schemas = specJson["components"]!!.jsonObject["schemas"]!!.jsonObject
        val bindingsBySchema = resolveResponseRootBindings(specJson)

        val discoveredDecls = LinkedHashSet<String>()
        val sitesByDecl = LinkedHashMap<String, EnumSite>()

        for (rootSchema in bindingsBySchema.keys.sorted()) {
            val rootObj = schemas[rootSchema]?.jsonObject ?: continue
            collectEnumSites(
                schemas = schemas,
                rootSchema = rootSchema,
                ownerSchema = rootSchema,
                schemaObj = rootObj,
                ownerPropPath = "",
                steps = emptyList(),
                visiting = setOf(rootSchema),
                discoveredDecls = discoveredDecls,
                sitesByDecl = sitesByDecl,
            )
        }

        assertTrue("Expected response enums in openapi-mobile.json, found 0", discoveredDecls.isNotEmpty())
        assertEquals(
            "Every discovered response enum declaration must have a synthesized decode site",
            discoveredDecls.size,
            sitesByDecl.size,
        )

        val failures = mutableListOf<String>()
        var checkedCount = 0

        for ((declKey, site) in sitesByDecl) {
            val binding = bindingsBySchema[site.rootSchema]
            if (binding == null) {
                failures += "$declKey: no generated Retrofit return type bound for root schema ${site.rootSchema}"
                continue
            }
            val payload = synthesizeForSite(
                schemas = schemas,
                schemaName = site.rootSchema,
                schemaObj = schemas[site.rootSchema]!!.jsonObject,
                remainingSteps = site.steps,
                visiting = setOf(site.rootSchema),
                injectUnknown = true,
            )
            val wirePayload: JsonElement = if (binding.isArray) JsonArray(listOf(payload)) else payload
            val rawJson = wirePayload.toString()
            val decodeResult = runCatching {
                val serializer = Serializer.kotlinxSerializationJson.serializersModule.serializer(binding.kotlinType)
                Serializer.kotlinxSerializationJson.decodeFromString(serializer, rawJson)
            }
            checkedCount++
            if (decodeResult.isFailure) {
                failures += "$declKey (root=${site.rootSchema}, op=${binding.method} ${binding.path} ${binding.status}): " +
                    "${decodeResult.exceptionOrNull()?.javaClass?.simpleName}: ${decodeResult.exceptionOrNull()?.message}"
            }
        }

        assertEquals(
            "Checked enum count must equal discovered response enum count in openapi-mobile.json",
            discoveredDecls.size,
            checkedCount,
        )
        assertTrue(
            "Failed decoding unknown enum values (${failures.size}/${discoveredDecls.size}):\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    private fun resolveResponseRootBindings(specJson: JsonObject): Map<String, ResponseRootBinding> {
        val generatedEndpoints = discoverGeneratedEndpoints()
            .associateBy { "${it.method} ${it.path}" }
        val pathsObj = specJson["paths"]!!.jsonObject
        val httpMethods = setOf("get", "head", "post", "put", "patch", "delete")
        val bindings = LinkedHashMap<String, ResponseRootBinding>()

        for ((path, pathItemEl) in pathsObj) {
            val pathItem = pathItemEl.jsonObject
            for (httpMethod in httpMethods) {
                val opObj = pathItem[httpMethod]?.jsonObject ?: continue
                val key = "${httpMethod.uppercase()} $path"
                val endpoint = generatedEndpoints[key]
                val responsesObj = opObj["responses"]?.jsonObject ?: continue
                for ((codeStr, respEl) in responsesObj) {
                    val status = codeStr.toIntOrNull() ?: continue
                    val contentObj = respEl.jsonObject["content"]?.jsonObject ?: continue
                    val mediaObj = (contentObj["application/json"] ?: contentObj["*/*"])?.jsonObject ?: continue
                    val schemaObj = mediaObj["schema"]?.jsonObject ?: continue
                    val directRef = schemaObj["\$ref"]?.jsonPrimitive?.contentOrNull
                    val arrayItemRef = if (schemaObj["type"]?.jsonPrimitive?.contentOrNull == "array") {
                        schemaObj["items"]?.jsonObject?.get("\$ref")?.jsonPrimitive?.contentOrNull
                    } else {
                        null
                    }
                    val schemaName = (directRef ?: arrayItemRef)?.substringAfterLast('/') ?: continue
                    val isArray = directRef == null && arrayItemRef != null
                    if (schemaName in bindings) continue
                    val kotlinType = if (status in 200..299 && endpoint?.responseType != null) {
                        endpoint.responseType
                    } else {
                        resolveModelClass(schemaName, isArray)
                    }
                    if (kotlinType != null) {
                        bindings[schemaName] = ResponseRootBinding(
                            schemaName = schemaName,
                            isArray = isArray,
                            method = httpMethod.uppercase(),
                            path = path,
                            status = status,
                            kotlinType = kotlinType,
                        )
                    }
                }
            }
        }
        return bindings
    }

    private fun resolveModelClass(schemaName: String, isArray: Boolean): Type? {
        val baseClass = runCatching {
            Class.forName("vn.unicom.thi360.core.network.generated.model.$schemaName")
        }.getOrNull() ?: return null
        if (!isArray) return baseClass
        return object : ParameterizedType {
            override fun getActualTypeArguments(): Array<Type> = arrayOf(baseClass)
            override fun getRawType(): Type = List::class.java
            override fun getOwnerType(): Type? = null
        }
    }

    private fun collectEnumSites(
        schemas: JsonObject,
        rootSchema: String,
        ownerSchema: String,
        schemaObj: JsonObject,
        ownerPropPath: String,
        steps: List<PathStep>,
        visiting: Set<String>,
        discoveredDecls: MutableSet<String>,
        sitesByDecl: MutableMap<String, EnumSite>,
    ) {
        val ref = schemaObj["\$ref"]?.jsonPrimitive?.contentOrNull
        if (ref != null) {
            val target = ref.substringAfterLast('/')
            if (target in visiting) return
            val targetObj = schemas[target]?.jsonObject ?: return
            collectEnumSites(
                schemas = schemas,
                rootSchema = rootSchema,
                ownerSchema = target,
                schemaObj = targetObj,
                ownerPropPath = "",
                steps = steps,
                visiting = visiting + target,
                discoveredDecls = discoveredDecls,
                sitesByDecl = sitesByDecl,
            )
            return
        }

        if (schemaObj["enum"] != null) {
            val declKey = "$ownerSchema::$ownerPropPath"
            discoveredDecls.add(declKey)
            sitesByDecl.putIfAbsent(declKey, EnumSite(declKey, rootSchema, steps))
            return
        }

        val discriminator = schemaObj["discriminator"]?.jsonObject
        val discProp = discriminator?.get("propertyName")?.jsonPrimitive?.contentOrNull
        val discMapping = discriminator?.get("mapping")?.jsonObject
        if (discProp != null && discMapping != null) {
            for ((discValue, targetRefEl) in discMapping) {
                val target = targetRefEl.jsonPrimitive.content.substringAfterLast('/')
                if (target in visiting) continue
                val targetObj = schemas[target]?.jsonObject ?: continue
                collectEnumSites(
                    schemas = schemas,
                    rootSchema = rootSchema,
                    ownerSchema = target,
                    schemaObj = targetObj,
                    ownerPropPath = "",
                    steps = steps + PathStep.Variant(discProp, discValue, target),
                    visiting = visiting + target,
                    discoveredDecls = discoveredDecls,
                    sitesByDecl = sitesByDecl,
                )
            }
        }

        schemaObj["allOf"]?.jsonArray?.forEach { sub ->
            collectEnumSites(
                schemas = schemas,
                rootSchema = rootSchema,
                ownerSchema = ownerSchema,
                schemaObj = sub.jsonObject,
                ownerPropPath = ownerPropPath,
                steps = steps,
                visiting = visiting,
                discoveredDecls = discoveredDecls,
                sitesByDecl = sitesByDecl,
            )
        }

        schemaObj["oneOf"]?.jsonArray?.forEach { sub ->
            collectEnumSites(
                schemas = schemas,
                rootSchema = rootSchema,
                ownerSchema = ownerSchema,
                schemaObj = sub.jsonObject,
                ownerPropPath = ownerPropPath,
                steps = steps,
                visiting = visiting,
                discoveredDecls = discoveredDecls,
                sitesByDecl = sitesByDecl,
            )
        }

        schemaObj["properties"]?.jsonObject?.forEach { (propName, propEl) ->
            val nextPropPath = if (ownerPropPath.isEmpty()) propName else "$ownerPropPath.$propName"
            collectEnumSites(
                schemas = schemas,
                rootSchema = rootSchema,
                ownerSchema = ownerSchema,
                schemaObj = propEl.jsonObject,
                ownerPropPath = nextPropPath,
                steps = steps + PathStep.Property(propName),
                visiting = visiting,
                discoveredDecls = discoveredDecls,
                sitesByDecl = sitesByDecl,
            )
        }

        schemaObj["items"]?.let { itemsEl ->
            if (itemsEl is JsonObject) {
                collectEnumSites(
                    schemas = schemas,
                    rootSchema = rootSchema,
                    ownerSchema = ownerSchema,
                    schemaObj = itemsEl,
                    ownerPropPath = "$ownerPropPath[]",
                    steps = steps + PathStep.ArrayItem,
                    visiting = visiting,
                    discoveredDecls = discoveredDecls,
                    sitesByDecl = sitesByDecl,
                )
            }
        }

        schemaObj["additionalProperties"]?.let { addPropsEl ->
            if (addPropsEl is JsonObject) {
                collectEnumSites(
                    schemas = schemas,
                    rootSchema = rootSchema,
                    ownerSchema = ownerSchema,
                    schemaObj = addPropsEl,
                    ownerPropPath = "$ownerPropPath{}",
                    steps = steps + PathStep.MapEntry,
                    visiting = visiting,
                    discoveredDecls = discoveredDecls,
                    sitesByDecl = sitesByDecl,
                )
            }
        }
    }

    private fun synthesizeForSite(
        schemas: JsonObject,
        schemaName: String?,
        schemaObj: JsonObject,
        remainingSteps: List<PathStep>,
        visiting: Set<String>,
        injectUnknown: Boolean,
    ): JsonElement {
        val ref = schemaObj["\$ref"]?.jsonPrimitive?.contentOrNull
        if (ref != null) {
            val target = ref.substringAfterLast('/')
            val targetObj = schemas[target]!!.jsonObject
            return synthesizeForSite(
                schemas = schemas,
                schemaName = target,
                schemaObj = targetObj,
                remainingSteps = remainingSteps,
                visiting = visiting + target,
                injectUnknown = injectUnknown,
            )
        }

        if (injectUnknown && remainingSteps.isEmpty() && schemaObj["enum"] != null) {
            return JsonPrimitive(UNKNOWN_ENUM_VALUE)
        }

        val nextStep = remainingSteps.firstOrNull()
        if (injectUnknown && nextStep is PathStep.Variant) {
            val targetObj = schemas[nextStep.targetSchema]!!.jsonObject
            val synthesized = synthesizeObject(
                schemas = schemas,
                schemaName = nextStep.targetSchema,
                schemaObj = targetObj,
                remainingSteps = remainingSteps.drop(1),
                visiting = visiting + nextStep.targetSchema,
                forcedDiscriminator = nextStep.discriminatorProperty to nextStep.discriminatorValue,
                injectUnknown = true,
            )
            return synthesized
        }

        val discriminator = schemaObj["discriminator"]?.jsonObject
        val discProp = discriminator?.get("propertyName")?.jsonPrimitive?.contentOrNull
        val discMapping = discriminator?.get("mapping")?.jsonObject
        if (discProp != null && discMapping != null) {
            val firstEntry = discMapping.entries.first()
            val target = firstEntry.value.jsonPrimitive.content.substringAfterLast('/')
            val targetObj = schemas[target]!!.jsonObject
            return synthesizeObject(
                schemas = schemas,
                schemaName = target,
                schemaObj = targetObj,
                remainingSteps = remainingSteps,
                visiting = visiting + target,
                forcedDiscriminator = discProp to firstEntry.key,
                injectUnknown = injectUnknown,
            )
        }

        if ((injectUnknown && nextStep is PathStep.ArrayItem) || schemaObj["type"]?.jsonPrimitive?.contentOrNull == "array") {
            val itemSchema = schemaObj["items"]?.jsonObject
            return if (itemSchema != null) {
                val isTargetArray = injectUnknown && nextStep is PathStep.ArrayItem
                val itemVal = synthesizeForSite(
                    schemas = schemas,
                    schemaName = null,
                    schemaObj = itemSchema,
                    remainingSteps = if (isTargetArray) remainingSteps.drop(1) else emptyList(),
                    visiting = visiting,
                    injectUnknown = isTargetArray,
                )
                buildJsonArray { add(itemVal) }
            } else {
                JsonArray(emptyList())
            }
        }

        if (injectUnknown && nextStep is PathStep.MapEntry) {
            val valSchema = schemaObj["additionalProperties"]?.jsonObject
            return buildJsonObject {
                if (valSchema != null) {
                    put(
                        "k1",
                        synthesizeForSite(
                            schemas = schemas,
                            schemaName = null,
                            schemaObj = valSchema,
                            remainingSteps = remainingSteps.drop(1),
                            visiting = visiting,
                            injectUnknown = true,
                        ),
                    )
                }
            }
        }

        if (schemaObj["enum"] != null) {
            val firstValid = schemaObj["enum"]!!.jsonArray
                .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .firstOrNull()
                ?: "VALUE"
            return JsonPrimitive(firstValid)
        }

        val type = schemaObj["type"]?.jsonPrimitive?.contentOrNull
        if (type == "object" || schemaObj["properties"] != null || schemaObj["allOf"] != null) {
            return synthesizeObject(
                schemas = schemas,
                schemaName = schemaName,
                schemaObj = schemaObj,
                remainingSteps = remainingSteps,
                visiting = visiting,
                forcedDiscriminator = null,
                injectUnknown = injectUnknown,
            )
        }

        return synthesizePrimitive(type, schemaObj["format"]?.jsonPrimitive?.contentOrNull)
    }

    private fun synthesizeObject(
        schemas: JsonObject,
        schemaName: String?,
        schemaObj: JsonObject,
        remainingSteps: List<PathStep>,
        visiting: Set<String>,
        forcedDiscriminator: Pair<String, String>?,
        injectUnknown: Boolean,
    ): JsonObject {
        val mergedProps = LinkedHashMap<String, JsonObject>()
        val requiredProps = LinkedHashSet<String>()

        fun mergeSchema(obj: JsonObject, seen: Set<String>) {
            val ref = obj["\$ref"]?.jsonPrimitive?.contentOrNull
            if (ref != null) {
                val t = ref.substringAfterLast('/')
                if (t in seen) return
                schemas[t]?.jsonObject?.let { mergeSchema(it, seen + t) }
                return
            }
            obj["allOf"]?.jsonArray?.forEach { mergeSchema(it.jsonObject, seen) }
            obj["required"]?.jsonArray?.forEach { requiredProps.add(it.jsonPrimitive.content) }
            obj["properties"]?.jsonObject?.forEach { (k, v) ->
                mergedProps[k] = v.jsonObject
            }
        }

        mergeSchema(schemaObj, emptySet())

        val targetPropStep = if (injectUnknown) remainingSteps.firstOrNull() as? PathStep.Property else null
        return buildJsonObject {
            if (forcedDiscriminator != null) {
                put(forcedDiscriminator.first, JsonPrimitive(forcedDiscriminator.second))
            }
            for ((propName, propSchema) in mergedProps) {
                if (forcedDiscriminator != null && propName == forcedDiscriminator.first) continue
                val isTarget = targetPropStep?.name == propName
                if (!isTarget && propName !in requiredProps) continue
                val childSteps = if (isTarget) remainingSteps.drop(1) else emptyList()
                val propRef = propSchema["\$ref"]?.jsonPrimitive?.contentOrNull?.substringAfterLast('/')
                if (!isTarget && propRef != null && propRef in visiting) continue
                put(
                    propName,
                    synthesizeForSite(
                        schemas = schemas,
                        schemaName = propRef,
                        schemaObj = propSchema,
                        remainingSteps = childSteps,
                        visiting = visiting,
                        injectUnknown = isTarget,
                    ),
                )
            }
            if (targetPropStep != null && targetPropStep.name !in mergedProps) {
                val addProps = schemaObj["additionalProperties"]?.jsonObject
                if (addProps != null) {
                    put(
                        targetPropStep.name,
                        synthesizeForSite(
                            schemas = schemas,
                            schemaName = null,
                            schemaObj = addProps,
                            remainingSteps = remainingSteps.drop(1),
                            visiting = visiting,
                            injectUnknown = true,
                        ),
                    )
                }
            }
        }
    }

    private fun synthesizePrimitive(type: String?, format: String?): JsonElement = when (type) {
        "string" -> when (format) {
            "uuid" -> JsonPrimitive("00000000-0000-0000-0000-000000000001")
            "date-time" -> JsonPrimitive("2026-12-15T10:00:00Z")
            "date" -> JsonPrimitive("2026-12-15")
            "uri", "url" -> JsonPrimitive("https://thi360.example.test/sample")
            else -> JsonPrimitive("sample")
        }
        "integer" -> JsonPrimitive(1)
        "number" -> JsonPrimitive(1.0)
        "boolean" -> JsonPrimitive(false)
        else -> JsonObject(emptyMap())
    }

    private data class GeneratedEndpoint(
        val method: String,
        val path: String,
        val responseType: Type?,
    )

    private fun discoverGeneratedEndpoints(): List<GeneratedEndpoint> {
        val generatedApiDir = listOf(
            File("build/generated/openapi/src/main/kotlin/vn/unicom/thi360/core/network/generated/api"),
            File("app/build/generated/openapi/src/main/kotlin/vn/unicom/thi360/core/network/generated/api"),
        ).firstOrNull { it.isDirectory }
            ?: error("Generated OpenAPI api directory not found")

        val apiClasses = generatedApiDir.listFiles { f -> f.isFile && f.extension == "kt" }
            .orEmpty()
            .map { file ->
                Class.forName("vn.unicom.thi360.core.network.generated.api.${file.nameWithoutExtension}")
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
                        responseType = extractSuspendResponseBodyType(method),
                    )
                }
            }
        }
        return endpoints
    }

    private fun extractSuspendResponseBodyType(method: java.lang.reflect.Method): Type? {
        val lastParam = method.genericParameterTypes.lastOrNull() as? ParameterizedType ?: return null
        if (lastParam.rawType != Continuation::class.java) return null
        val contArg = unwrapWildcard(lastParam.actualTypeArguments.firstOrNull()) as? ParameterizedType ?: return null
        if (contArg.rawType != Response::class.java) return null
        return unwrapWildcard(contArg.actualTypeArguments.firstOrNull())
    }

    private fun unwrapWildcard(type: Type?): Type? = when (type) {
        is WildcardType -> type.lowerBounds.firstOrNull() ?: type.upperBounds.firstOrNull()
        else -> type
    }

    @Test
    fun sendingUnknownPlaceholderValueInBodyQueryOrPathIsBlockedBeforeNetwork() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
            val noOpLogger = object : AppLogger {
                override fun debug(tag: String, message: String) = Unit
                override fun warn(tag: String, message: String) = Unit
            }
            val stack = Thi360ApiFactory.createSessionStack(
                baseUrl = server.url("/").toString(),
                environment = Environment.DEV,
                tokenStore = InMemoryTokenStore(null),
                localeProvider = { AppLocale.VI },
                logger = noOpLogger,
                resolveAccountIdOnAuth = false,
                appBuildInfo = AppBuildInfo(build = 26121501L, version = "1.0.0"),
            )
            val jsonMedia = "application/json; charset=utf-8".toMediaType()

            val bodyBlocked = runCatching {
                stack.authenticatedOkHttpClient.newCall(
                    Request.Builder()
                        .url(server.url("/api/v1/me/attempts/test"))
                        .post("""{"state":"unknown_default_open_api"}""".toRequestBody(jsonMedia))
                        .build(),
                ).execute()
            }
            assertTrue(
                "Request body with unknown_default_open_api must be blocked locally",
                bodyBlocked.exceptionOrNull() is IOException,
            )

            val queryBlocked = runCatching {
                stack.authenticatedOkHttpClient.newCall(
                    Request.Builder()
                        .url(server.url("/api/v1/me/orders?state=unknown_default_open_api"))
                        .get()
                        .build(),
                ).execute()
            }
            assertTrue(
                "Request query with unknown_default_open_api must be blocked locally",
                queryBlocked.exceptionOrNull() is IOException,
            )

            val pathBlocked = runCatching {
                stack.authenticatedOkHttpClient.newCall(
                    Request.Builder()
                        .url(server.url("/api/v1/me/unknown_default_open_api"))
                        .get()
                        .build(),
                ).execute()
            }
            assertTrue(
                "Request path with unknown_default_open_api must be blocked locally",
                pathBlocked.exceptionOrNull() is IOException,
            )

            assertEquals(
                "No blocked request may reach MockWebServer",
                0,
                server.requestCount,
            )

            stack.publicOkHttpClient.newCall(
                Request.Builder()
                    .url(server.url("/api/v1/public/ping"))
                    .get()
                    .build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
            }
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun interceptorEnumGuardCoversAllRequestEnumParamsAndFieldsInMobileOpenApi() {
        val specJson = Json.parseToJsonElement(
            ContractFixtureLoader.openApiSpecFile().readText(Charsets.UTF_8),
        ).jsonObject
        val schemas = specJson["components"]!!.jsonObject["schemas"]!!.jsonObject
        val paths = specJson["paths"]!!.jsonObject
        val httpMethods = setOf("get", "head", "post", "put", "patch", "delete")
        val queryEnumParams = LinkedHashSet<String>()
        val bodyEnumFields = LinkedHashSet<String>()

        fun collectBodyEnumFields(schemaObj: JsonObject, propName: String?, visiting: Set<String>) {
            val ref = schemaObj["\$ref"]?.jsonPrimitive?.contentOrNull
            if (ref != null) {
                val target = ref.substringAfterLast('/')
                if (target in visiting) return
                schemas[target]?.jsonObject?.let {
                    collectBodyEnumFields(it, propName, visiting + target)
                }
                return
            }
            if (schemaObj["enum"] != null && propName != null) {
                bodyEnumFields.add(propName)
                return
            }
            schemaObj["properties"]?.jsonObject?.forEach { (k, v) ->
                (v as? JsonObject)?.let { collectBodyEnumFields(it, k, visiting) }
            }
            (schemaObj["items"] as? JsonObject)?.let { collectBodyEnumFields(it, propName, visiting) }
            schemaObj["allOf"]?.jsonArray?.forEach { sub ->
                (sub as? JsonObject)?.let { collectBodyEnumFields(it, propName, visiting) }
            }
            schemaObj["oneOf"]?.jsonArray?.forEach { sub ->
                (sub as? JsonObject)?.let { collectBodyEnumFields(it, propName, visiting) }
            }
        }

        for ((_, pathItemEl) in paths) {
            val pathItem = pathItemEl.jsonObject
            for (method in httpMethods) {
                val op = pathItem[method]?.jsonObject ?: continue
                op["parameters"]?.jsonArray?.forEach { pEl ->
                    val pObj = pEl.jsonObject
                    val paramIn = pObj["in"]?.jsonPrimitive?.contentOrNull
                    val name = pObj["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                    val schema = pObj["schema"]?.jsonObject ?: return@forEach
                    if (paramIn == "query" && schema["enum"] != null) {
                        queryEnumParams.add(name)
                    }
                }
                val bodySchema = op["requestBody"]?.jsonObject
                    ?.get("content")?.jsonObject
                    ?.get("application/json")?.jsonObject
                    ?.get("schema")?.jsonObject
                if (bodySchema != null) {
                    collectBodyEnumFields(bodySchema, null, emptySet())
                }
            }
        }

        assertTrue("Expected query enum params in openapi-mobile.json", queryEnumParams.isNotEmpty())
        assertTrue("Expected body enum fields in openapi-mobile.json", bodyEnumFields.isNotEmpty())
        val missingQuery = queryEnumParams - Thi360RequestInterceptor.ENUM_QUERY_PARAM_NAMES
        val missingBody = bodyEnumFields - Thi360RequestInterceptor.ENUM_BODY_FIELD_NAMES
        assertTrue("Missing query enum params in Thi360RequestInterceptor: $missingQuery", missingQuery.isEmpty())
        assertTrue("Missing body enum fields in Thi360RequestInterceptor: $missingBody", missingBody.isEmpty())
    }

    companion object {
        private const val UNKNOWN_ENUM_VALUE = "__UNKNOWN_FUTURE_ENUM_VALUE__"
    }
}
