package com.nuvio.app.features.aisearch

import android.app.Application
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AiSearchRepositoryTest {
    private val realAi = AiSearchRepository.ai

    @AfterTest
    fun reset() {
        AiSearchRepository.clear()
        AiSearchRepository.ai = realAi
    }

    private fun item(name: String, type: String = "movie") = MetaPreview(id = name, type = type, name = name, releaseInfo = "2020")

    private fun source(vararg names: String, delayMs: Long = 0) = AiSearchSource(isSeries = false) { title ->
        delay(delayMs)
        names.filter { it == title }.map(::item)
    }

    private fun suggest(vararg names: String) {
        AiSearchRepository.ai = FakePhoneAi { names.joinToString("\n") { "movie | $it | 2020 | why $it" } }
    }

    private fun settled(): AiSearchUiState = runBlocking {
        withTimeout(5_000) { AiSearchRepository.uiState.first { !it.isLoading } }
    }

    @Test
    fun keepsTheAisOrderAndDropsTitlesNoSourceHas() {
        suggest("Slow", "Invented", "Fast")
        AiSearchRepository.ask(" mood ", listOf(source("Slow", delayMs = 200), source("Fast")))
        val state = settled()
        assertEquals("mood", state.request)
        assertEquals(listOf("Slow" to "why Slow", "Fast" to "why Fast"), state.results.map { it.item.name to it.reason })
    }

    @Test
    fun aBrokenSourceDoesNotHideTheNextOne() {
        suggest("Film")
        AiSearchRepository.ask("mood", listOf(AiSearchSource(false) { error("down") }, source("Film")))
        assertEquals(listOf("Film"), settled().results.map { it.item.name })
    }

    @Test
    fun namesWhatWentWrong() {
        suggest("Invented")
        AiSearchRepository.ask("a", listOf(source("Film")))
        assertEquals(AiSearchProblem.NotInSources, settled().problem)
        suggest()
        AiSearchRepository.ask("b", listOf(source("Film")))
        assertEquals(AiSearchProblem.NoIdeas, settled().problem)
        AiSearchRepository.ask("c", emptyList<AiSearchSource>())
        assertEquals(AiSearchProblem.NoSources, settled().problem)
    }

    @Test
    fun mixesInNewTitlesTheAiHasNeverHeardOf() {
        val year = CurrentDateProvider.todayIsoDate().year()
        val page = FreshPage(0) {
            listOf(item("New Fit"), item("New Miss")).map { it.copy(releaseInfo = "$year") } + item("Old")
        }
        AiSearchRepository.ai = FakePhoneAi { request ->
            when {
                "New titles:" !in request -> "movie | Classic | 2020 | why Classic\nmovie | Other | 2020 | why Other"
                "Old" in request -> error("Only new titles are offered")
                else -> "1 | why New"
            }
        }
        AiSearchRepository.ask("mood", listOf(source("Classic", "Other")), listOf(page, FreshPage(1) { error("down") }))
        assertEquals(listOf("Classic", "New Fit", "Other"), settled().results.map { it.item.name })
    }

    @Test
    fun newTitlesStandAloneWhenTheAiKnowsNone() {
        val year = CurrentDateProvider.todayIsoDate().year()
        AiSearchRepository.ai = FakePhoneAi { if ("New titles:" in it) "1 | Fits." else "none" }
        AiSearchRepository.ask("what is new", emptyList(), listOf(FreshPage(0) { listOf(item("New").copy(releaseInfo = "$year")) }))
        assertEquals(listOf("New"), settled().results.map { it.item.name })
        assertEquals(null, settled().problem)
    }

    @Test
    fun aNewerRequestReplacesOneStillRunning() {
        val never = CompletableDeferred<String>()
        AiSearchRepository.ai = FakePhoneAi { if (it == "old") never.await() else "movie | Film | 2020 | Fits." }
        AiSearchRepository.ask("old", listOf(source("Film")))
        AiSearchRepository.ask("new", listOf(source("Film")))
        never.complete("none")
        assertEquals("new", settled().request)
        assertEquals(1, settled().results.size)
    }

    @Test
    fun downloadsOnlyWhenAskedAndCanBeTriedAgain() {
        var fails = true
        AiSearchRepository.ai = FakePhoneAi(
            status = PhoneAiStatus.NeedsDownload,
            download = {
                emit(40)
                if (fails) throw AiSearchException(AiSearchProblem.NoSpace)
            },
        )
        AiSearchRepository.checkSetup()
        awaitSetup(AiSearchSetup.NeedsDownload())
        AiSearchRepository.download()
        awaitSetup(AiSearchSetup.NeedsDownload(AiSearchProblem.NoSpace))
        fails = false
        AiSearchRepository.download()
        awaitSetup(AiSearchSetup.Ready)
    }

    @Test
    fun aPhoneWithoutAiSaysSo() {
        AiSearchRepository.ai = FakePhoneAi(status = PhoneAiStatus.Unavailable)
        AiSearchRepository.checkSetup()
        awaitSetup(AiSearchSetup.Unavailable)
    }

    @Test
    fun followsADownloadStartedEarlierAndCanStopIt() {
        AiSearchRepository.ai = FakePhoneAi(
            status = PhoneAiStatus.Downloading,
            download = {
                emit(12)
                awaitCancellation()
            },
        )
        AiSearchRepository.checkSetup()
        awaitSetup(AiSearchSetup.Downloading(12))
        AiSearchRepository.removeModel()
        awaitSetup(AiSearchSetup.NeedsDownload())
    }

    @Test
    fun showsTitlesWhileTheAiIsStillWriting() {
        val rest = CompletableDeferred<Unit>()
        AiSearchRepository.ai = object : PhoneAi by FakePhoneAi() {
            override fun answer(instructions: String, request: String) = flow {
                emit("movie | First | 2020 | why\nmovie | Sec")
                rest.await()
                emit("ond | 2020 | why")
            }
        }
        AiSearchRepository.ask("mood", listOf(source("First", "Second")))
        val early = runBlocking { withTimeout(5_000) { AiSearchRepository.uiState.first { it.results.isNotEmpty() } } }
        assertEquals(true, early.isLoading)
        rest.complete(Unit)
        assertEquals(listOf("First", "Second"), settled().results.map { it.item.name })
    }

    @Test
    fun findsATitleTheAiFiledUnderTheWrongKind() {
        AiSearchRepository.ai = FakePhoneAi { "series | Film | 2020 | why" }
        AiSearchRepository.ask("mood", listOf(source("Film")))
        assertEquals(listOf("Film"), settled().results.map { it.item.name })
    }

    private fun awaitSetup(wanted: AiSearchSetup) = runBlocking {
        withTimeout(5_000) { AiSearchRepository.setup.first { it == wanted } }
        // The job that set it may still be finishing, and a running one ignores the next call.
        delay(100)
    }
}
