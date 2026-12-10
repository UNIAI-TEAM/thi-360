package vn.unicom.thi360.feature.result

import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.session.SessionCleanup
import vn.unicom.thi360.feature.analysis.AnalysisCompetencyLevelCode
import vn.unicom.thi360.testing.ContractFakeServer

class ResultRepositoryTest {

    private lateinit var server: ContractFakeServer
    private var nowMillis: Long = 10_000L

    @Before
    fun setUp() {
        server = ContractFakeServer().start()
        nowMillis = 10_000L
        ResultSessionMemory.clearAllForTesting()
    }

    @After
    fun tearDown() {
        ResultSessionMemory.clearAllForTesting()
        server.shutdown()
    }

    @Test
    fun resultAlwaysCallsServerFreshWhileCatalogOptionsCacheReusesWithinFiveMinutes() = runTest {
        ResultTestFixtures.installCatalogRoutes(server)
        val scoredRaw = ResultTestFixtures.readIndexedRaw("getResult", 200, "scored")
        server.respondJson("GET", "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_1}/result", 200, scoredRaw)
        server.respondJson("GET", "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_2}/result", 200, scoredRaw)

        val stack = ResultTestFixtures.createSignedInStack(
            server = server,
            clockMillis = { nowMillis },
        )
        val repository = ResultRepository.fromSessionStack(
            sessionStack = stack,
            clockMillis = { nowMillis },
        )

        val first = repository.result(ResultTestFixtures.ATTEMPT_UUID_1)
        assertTrue(first is ApiResult.Success)
        val exams1 = repository.loadExamKinds()
        val subjects1 = repository.loadSubjects()
        assertTrue(exams1.containsKey("HSA"))
        assertTrue(subjects1.containsKey("TOAN"))

        nowMillis += 30_000L
        assertTrue(repository.result(ResultTestFixtures.ATTEMPT_UUID_1) is ApiResult.Success)
        assertTrue(repository.result(ResultTestFixtures.ATTEMPT_UUID_2) is ApiResult.Success)
        assertEquals(exams1, repository.loadExamKinds())
        assertEquals(subjects1, repository.loadSubjects())

        assertEquals(
            2,
            server.requestCount("GET", "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_1}/result"),
        )
        assertEquals(
            1,
            server.requestCount("GET", "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_2}/result"),
        )
        val catalogCalls = server.requests("GET", "/api/v1/catalog/options")
        assertEquals(2, catalogCalls.size)
        assertEquals(setOf("EXAM", "SUBJECT"), catalogCalls.map { it.requestUrl?.queryParameter("group") }.toSet())

        nowMillis += 301_000L
        assertTrue(repository.loadExamKinds().containsKey("HSA"))
        assertEquals(3, server.requestCount("GET", "/api/v1/catalog/options"))
    }

    @Test
    fun reviewResultCacheExpiresAfterSixtySecondsAndClearsOnSessionCleanup() = runTest {
        ResultTestFixtures.installCatalogRoutes(server)
        val scoredRaw = ResultTestFixtures.readIndexedRaw("getResult", 200, "scored")
        server.respondJson("GET", "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_1}/result", 200, scoredRaw)

        val cleanupRoot = java.nio.file.Files.createTempDirectory("result-cleanup-test").toFile()
        val cleanup = SessionCleanup(cleanupRoot)
        try {
            val stack = ResultTestFixtures.createSignedInStack(
                server = server,
                clockMillis = { nowMillis },
                sessionCleanup = cleanup,
            )
            val memory = ResultSessionMemory.forSession(
                sessionStack = stack,
                sessionCleanup = cleanup,
                clockMillis = { nowMillis },
            )

            assertTrue(memory.repository.result(ResultTestFixtures.ATTEMPT_UUID_1) is ApiResult.Success)
            assertNotNull(memory.repository.cachedResultIfFresh(ResultTestFixtures.ATTEMPT_UUID_1))

            nowMillis += 60_000L
            assertNotNull(memory.repository.cachedResultIfFresh(ResultTestFixtures.ATTEMPT_UUID_1))

            nowMillis += 1L
            assertNull(memory.repository.cachedResultIfFresh(ResultTestFixtures.ATTEMPT_UUID_1))

            assertTrue(memory.repository.result(ResultTestFixtures.ATTEMPT_UUID_1) is ApiResult.Success)
            assertNotNull(memory.repository.cachedResultIfFresh(ResultTestFixtures.ATTEMPT_UUID_1))

            cleanup.onLogout("acc-1")
            assertNull(memory.repository.cachedResultIfFresh(ResultTestFixtures.ATTEMPT_UUID_1))
        } finally {
            cleanupRoot.deleteRecursively()
        }
    }

    @Test
    fun invalidAttemptIdReturns404WithoutNetworkCall() = runTest {
        val stack = ResultTestFixtures.createSignedInStack(server = server)
        val repository = ResultRepository.fromSessionStack(stack)

        val res = repository.result("not-a-uuid")
        assertTrue(res is ApiResult.HttpFailure && res.statusCode == 404)
        val rev = repository.review("not-a-uuid")
        assertTrue(rev is ApiResult.HttpFailure && rev.statusCode == 404)
        assertEquals(0, server.totalRequestCount)
    }

    @Test
    fun cr1ResultEvaluationFixturesDecodeAndMapFullPendingAndAbsent() = runTest {
        fun readCr1(name: String): String {
            val contractsDir = checkNotNull(ContractFixtureLoader.openApiSpecFile().parentFile?.parentFile)
            return File(contractsDir, "fixtures/cr1/$name").readText(Charsets.UTF_8)
        }

        server.respondJson(
            "GET",
            "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_1}/result",
            200,
            readCr1("result-evaluation-full.json"),
        )
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_2}/result",
            200,
            readCr1("result-evaluation-pending.json"),
        )
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/${ResultTestFixtures.ATTEMPT_UUID_3}/result",
            200,
            readCr1("result-without-evaluation.json"),
        )

        val stack = ResultTestFixtures.createSignedInStack(server = server)
        val repository = ResultRepository.fromSessionStack(stack)

        val fullOutcome = repository.result(ResultTestFixtures.ATTEMPT_UUID_1)
        assertTrue(fullOutcome is ApiResult.Success)
        val fullEval = ResultEvaluationMapper.map((fullOutcome as ApiResult.Success).data.evaluation)
        assertNotNull(fullEval)
        assertEquals(AnalysisCompetencyLevelCode.VERY_WEAK, fullEval!!.level.code)
        assertEquals(0.06, fullEval.rate!!, 1e-9)
        assertEquals(3, fullEval.correct)
        assertEquals(9, fullEval.wrong)
        assertEquals(38, fullEval.blank)
        assertEquals(0, fullEval.pendingReview)
        assertEquals(2, fullEval.questionTypeStats.size)
        assertEquals(AnalysisCompetencyLevelCode.VERY_WEAK, fullEval.questionTypeStats[0].level?.code)
        assertEquals(AnalysisCompetencyLevelCode.NOT_ENOUGH, fullEval.questionTypeStats[1].level?.code)
        assertEquals(3, fullEval.difficultyStats.size)
        assertEquals("UNASSIGNED", fullEval.difficultyStats[2].levelCode)
        assertEquals(AnalysisCompetencyLevelCode.NOT_ENOUGH, fullEval.difficultyStats[2].level?.code)

        val pendingOutcome = repository.result(ResultTestFixtures.ATTEMPT_UUID_2)
        assertTrue(pendingOutcome is ApiResult.Success)
        val pendingEval = ResultEvaluationMapper.map((pendingOutcome as ApiResult.Success).data.evaluation)
        assertNotNull(pendingEval)
        assertEquals(AnalysisCompetencyLevelCode.FAIR, pendingEval!!.level.code)
        assertEquals(12, pendingEval.correct)
        assertEquals(6, pendingEval.wrong)
        assertEquals(2, pendingEval.pendingReview)

        val absentOutcome = repository.result(ResultTestFixtures.ATTEMPT_UUID_3)
        assertTrue(absentOutcome is ApiResult.Success)
        assertNull((absentOutcome as ApiResult.Success).data.evaluation)
        assertNull(ResultEvaluationMapper.map(absentOutcome.data.evaluation))
    }
}
