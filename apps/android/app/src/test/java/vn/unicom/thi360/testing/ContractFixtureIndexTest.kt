package vn.unicom.thi360.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.feature.player.PlayerTestFixtures

/** P2-D-107: an exact variant wins over a file name that only contains the filter. */
class ContractFixtureIndexTest {

    @Test
    fun abortedFindsTheAbortedFixtureNotTheBusyOne() {
        val entry = ContractFixtureIndex.find("getState", 200, "aborted")
        assertEquals("aborted", entry.variant)
        assertTrue(entry.fileName, entry.fileName.endsWith("attempts-detail-200-aborted.json"))
        // Callers such as PlayerWaitingRetryTest and AttemptLocalDataTest decode this file.
        assertEquals(
            AttemptStateResponse.AbortReason.STALE_STARTING,
            PlayerTestFixtures.attemptState("aborted").abortReason,
        )
    }

    @Test
    fun theBusyFixtureIsStillFoundByItsOwnVariant() {
        val entry = ContractFixtureIndex.find("getState", 200, "aborted-generation-busy")
        assertTrue(entry.fileName, entry.fileName.endsWith("attempts-detail-200-aborted-generation-busy.json"))
    }

    @Test
    fun aFileNameFilterAndABlankFilterKeepTheirFirstMatch() {
        val byName = ContractFixtureIndex.find("listMyExams", 200, "my-exams-list-200.json")
        assertTrue(byName.fileName, byName.fileName.endsWith("my-exams-list-200.json"))
        val blank = ContractFixtureIndex.find("listMyExams", 200, "")
        assertEquals(ContractFixtureIndex.find("listMyExams", 200, null).fileName, blank.fileName)
    }
}
