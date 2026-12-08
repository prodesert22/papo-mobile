package chat.papo.mobile

import chat.papo.mobile.platform.IosVoiceEngine
import chat.papo.mobile.platform.IosVoiceEngineFactory
import chat.papo.mobile.platform.RtcBridge
import chat.papo.mobile.platform.RtcDone
import chat.papo.mobile.platform.RtcEvents
import chat.papo.mobile.platform.RtcRoute
import chat.papo.mobile.platform.routeKindOf
import chat.papo.mobile.voice.AudioOutputKind
import chat.papo.mobile.voice.EngineConnection
import chat.papo.mobile.voice.IceServer
import chat.papo.mobile.voice.LocalCandidate
import chat.papo.mobile.voice.MediaPermission
import chat.papo.mobile.voice.VoiceSlots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** O motor de chamadas do iOS contra uma [RtcBridge] falsa: o que o Kotlin decide, sem o libwebrtc nem o AVAudioSession. */
@OptIn(ExperimentalCoroutinesApi::class)
class IosVoiceEngineTest {
    private val rtc = FakeRtc()
    private val engine = IosVoiceEngine(rtc)
    private val slots = VoiceSlots(video = 2, audio = 3, screenAudio = 1)
    private val localCandidates = mutableListOf<LocalCandidate>()

    private suspend fun open() =
        engine.open(listOf(IceServer(listOf("stun:example.test"), null, null)), slots) { localCandidates += it }

    // Permissões

    @Test
    fun microphonePermissionIsAskedWithoutTheCameraFlag() = runTest {
        assertTrue(engine.ensurePermission(MediaPermission.Microphone))
        assertEquals(false, rtc.askedCamera)
    }

    @Test
    fun deniedCameraPermissionIsFalse() = runTest {
        rtc.permissionGranted = false
        assertFalse(engine.ensurePermission(MediaPermission.Camera))
        assertEquals(true, rtc.askedCamera)
    }

    // Abertura

    @Test
    fun openAsksForEverySlotAndCountsTheMicrophonesWithTheScreenAudio() = runTest {
        open()
        assertEquals(2, rtc.openedVideoSlots)
        assertEquals(4, rtc.openedAudioSlots)
        assertEquals(listOf("stun:example.test"), rtc.openedServers.single().urls)
        assertEquals(listOf(null, null), engine.remoteVideo.value)
    }

    @Test
    fun remoteVideoEventsFillTheirSlotAndIgnoreSlotsThatDoNotExist() = runTest {
        open()
        val track = Any()
        rtc.events.remoteVideo(1, track)
        assertNull(engine.remoteVideo.value[0])
        assertSame(track, assertNotNull(engine.remoteVideo.value[1]).native)
        rtc.events.remoteVideo(5, Any())
        assertEquals(2, engine.remoteVideo.value.size)
        rtc.events.remoteVideo(1, null)
        assertNull(engine.remoteVideo.value[1])
    }

    @Test
    fun openFailureCarriesTheBridgeMessage() = runTest {
        rtc.openReply = Reply(false, "sem áudio")
        assertEquals("sem áudio", assertFailsWith<IllegalStateException> { open() }.message)
    }

    @Test
    fun openFailureWithoutMessageUsesTheDefaultOne() = runTest {
        rtc.openReply = Reply(false, null)
        assertEquals("não foi possível criar a conexão WebRTC", assertFailsWith<IllegalStateException> { open() }.message)
    }

    @Test
    fun openAfterCloseFailsWithoutTouchingTheBridge() = runTest {
        engine.close()
        assertFailsWith<IllegalStateException> { open() }
        assertEquals(0, rtc.opens)
    }

    @Test
    fun connectionStateCodesMapToTheEngineStates() = runTest {
        open()
        val expected = listOf(
            0 to EngineConnection.New,
            1 to EngineConnection.Connecting,
            2 to EngineConnection.Connected,
            3 to EngineConnection.Disconnected,
            4 to EngineConnection.Failed,
            5 to EngineConnection.Closed,
        )
        for ((code, state) in expected) {
            rtc.events.connectionState(2)
            rtc.events.connectionState(code)
            assertEquals(state, engine.connection.value, "código $code")
        }
    }

    @Test
    fun unknownConnectionStateCodeIsIgnored() = runTest {
        open()
        rtc.events.connectionState(2)
        rtc.events.connectionState(99)
        assertEquals(EngineConnection.Connected, engine.connection.value)
    }

    @Test
    fun localCandidatesReachTheCallbackUntilClose() = runTest {
        open()
        rtc.events.localCandidate("candidate:1", "0", 0)
        assertEquals("candidate:1", localCandidates.single().candidate)
        assertEquals("0", localCandidates.single().sdpMid)
        assertEquals(0, localCandidates.single().sdpMLineIndex)
        engine.close()
        rtc.events.localCandidate("candidate:2", null, 1)
        assertEquals(1, localCandidates.size)
    }

    // Negociação

    @Test
    fun createOfferSetsTheLocalDescriptionAndReturnsTheSdp() = runTest {
        open()
        assertEquals("offer-sdp", engine.createOffer())
        assertEquals(listOf("createOffer", "setLocalOffer:offer-sdp"), rtc.calls.filter { it.contains("Offer") })
    }

    @Test
    fun createOfferFailureCarriesTheMessageAndSkipsTheLocalDescription() = runTest {
        open()
        rtc.offerReply = Reply(false, "sem oferta")
        assertEquals("sem oferta", assertFailsWith<IllegalStateException> { engine.createOffer() }.message)
        assertFalse(rtc.calls.any { it.startsWith("setLocalOffer") })
    }

    @Test
    fun createOfferWithoutSdpFails() = runTest {
        open()
        rtc.offerReply = Reply(true, null)
        assertEquals("falha ao criar a oferta", assertFailsWith<IllegalStateException> { engine.createOffer() }.message)
    }

    @Test
    fun localDescriptionRefusalFailsTheOffer() = runTest {
        open()
        rtc.localReply = Reply(false, "estado errado")
        assertEquals("estado errado", assertFailsWith<IllegalStateException> { engine.createOffer() }.message)
    }

    @Test
    fun localDescriptionRefusalWithoutMessageUsesTheDefaultOne() = runTest {
        open()
        rtc.localReply = Reply(false, null)
        assertEquals("descrição de sessão recusada", assertFailsWith<IllegalStateException> { engine.createOffer() }.message)
    }

    @Test
    fun negotiationAfterCloseFails() = runTest {
        open()
        engine.close()
        assertEquals("conexão fechada", assertFailsWith<IllegalStateException> { engine.createOffer() }.message)
        assertEquals("conexão fechada", assertFailsWith<IllegalStateException> { engine.applyAnswer(ANSWER) }.message)
    }

    @Test
    fun remoteCandidatesWaitForTheAnswerAndKeepTheirOrder() = runTest {
        open()
        engine.addRemoteCandidate("c1", "0", 0)
        engine.addRemoteCandidate("c2", null, null)
        assertTrue(rtc.remoteCandidates.isEmpty())
        engine.applyAnswer(ANSWER)
        assertEquals(listOf(Candidate("c1", "0", 0), Candidate("c2", null, 0)), rtc.remoteCandidates)
        engine.addRemoteCandidate("c3", "1", 1)
        assertEquals(Candidate("c3", "1", 1), rtc.remoteCandidates.last())
        assertEquals(3, rtc.remoteCandidates.size)
    }

    @Test
    fun refusedAnswerKeepsTheCandidatesQueuedForTheNextOne() = runTest {
        open()
        engine.addRemoteCandidate("c1", "0", 0)
        rtc.remoteReply = Reply(false, "recusada")
        assertEquals("recusada", assertFailsWith<IllegalStateException> { engine.applyAnswer(ANSWER) }.message)
        assertTrue(rtc.remoteCandidates.isEmpty())
        rtc.remoteReply = Reply(true, null)
        engine.applyAnswer(ANSWER)
        assertEquals(listOf(Candidate("c1", "0", 0)), rtc.remoteCandidates)
    }

    @Test
    fun closingWhileTheAnswerIsPendingDropsItAndWhatWaitedForIt() = runTest {
        open()
        engine.addRemoteCandidate("c1", "0", 0)
        engine.setRemoteAudioGain("papo-audio-1", 1.0)
        rtc.hold = true
        val answering = async(start = CoroutineStart.UNDISPATCHED) { engine.applyAnswer(ANSWER) }
        engine.close()
        rtc.pending!!.finished(true, null)
        answering.await()
        assertTrue(rtc.remoteCandidates.isEmpty())
        assertTrue(rtc.gains.isEmpty())
    }

    @Test
    fun candidatesAfterCloseAreDropped() = runTest {
        open()
        engine.applyAnswer(ANSWER)
        engine.close()
        engine.addRemoteCandidate("c1", "0", 0)
        assertTrue(rtc.remoteCandidates.isEmpty())
    }

    @Test
    fun cancelledOfferIgnoresTheLateAnswerOfTheBridge() = runTest {
        open()
        rtc.hold = true
        val offer = async(start = CoroutineStart.UNDISPATCHED) { engine.createOffer() }
        offer.cancel()
        rtc.pending!!.finished(true, "offer-late")
        assertFailsWith<CancellationException> { offer.await() }
        assertFalse(rtc.calls.any { it.startsWith("setLocalOffer") })
    }

    // Ganho por faixa

    @Test
    fun gainWaitsForTheAnswerThenFollowsTheMidOfTheTrack() = runTest {
        open()
        engine.setRemoteAudioGain("papo-audio-2", 0.5)
        assertTrue(rtc.gains.isEmpty())
        engine.applyAnswer(ANSWER)
        assertEquals(listOf("4" to 0.5), rtc.gains)
        engine.setRemoteAudioGain("papo-audio-1", 0.0)
        assertEquals("3" to 0.0, rtc.gains.last())
    }

    @Test
    fun everyGainSetBeforeTheAnswerIsAppliedWhenItArrives() = runTest {
        open()
        engine.setRemoteAudioGain("papo-audio-1", 0.25)
        engine.setRemoteAudioGain("papo-audio-2", 0.75)
        engine.applyAnswer(ANSWER)
        assertEquals(setOf("3" to 0.25, "4" to 0.75), rtc.gains.toSet())
        assertEquals(2, rtc.gains.size)
    }

    @Test
    fun gainIsClampedUnknownTracksAndNaNAreIgnored() = runTest {
        open()
        engine.applyAnswer(ANSWER)
        engine.setRemoteAudioGain("papo-audio-1", 25.0)
        engine.setRemoteAudioGain("papo-audio-1", -3.0)
        engine.setRemoteAudioGain("papo-audio-9", 1.0)
        engine.setRemoteAudioGain("papo-audio-2", Double.NaN)
        assertEquals(listOf("3" to 10.0, "3" to 0.0), rtc.gains)
    }

    @Test
    fun gainsAreForgottenOnClose() = runTest {
        open()
        engine.applyAnswer(ANSWER)
        engine.close()
        engine.setRemoteAudioGain("papo-audio-1", 1.0)
        assertTrue(rtc.gains.isEmpty())
    }

    // Microfone, câmera e tela

    @Test
    fun microphoneFollowsTheRequestUntilClose() = runTest {
        open()
        engine.setMicrophoneEnabled(true)
        engine.setMicrophoneEnabled(false)
        engine.close()
        engine.setMicrophoneEnabled(true)
        assertEquals(listOf(true, false), rtc.microphone)
    }

    @Test
    fun cameraStartsThroughTheBridgeAndItsTrackComesByEvent() = runTest {
        open()
        assertTrue(engine.startCamera())
        val track = Any()
        rtc.events.localCamera(track, true)
        val handle = assertNotNull(engine.localCamera.value)
        assertSame(track, handle.native)
        assertTrue(handle.mirrored)
    }

    @Test
    fun cameraThatDidNotOpenIsFalseAndLeavesNoTrack() = runTest {
        open()
        rtc.cameraReply = Reply(false, null)
        assertFalse(engine.startCamera())
        assertNull(engine.localCamera.value)
    }

    @Test
    fun cameraTakenByAnotherAppClearsTheTrack() = runTest {
        open()
        rtc.events.localCamera(Any(), false)
        rtc.events.localCamera(null, false)
        assertNull(engine.localCamera.value)
    }

    @Test
    fun switchingTheCameraGivesANewHandleWithTheNewMirroring() = runTest {
        open()
        val track = Any()
        rtc.events.localCamera(track, true)
        val before = engine.localCamera.value
        engine.switchCamera()
        rtc.events.localCamera(track, false)
        assertEquals(1, rtc.switches)
        assertFalse(assertNotNull(engine.localCamera.value).mirrored)
        assertFalse(before === engine.localCamera.value)
    }

    @Test
    fun stoppingTheCameraAsksTheBridgeAndClearsTheTrack() = runTest {
        open()
        rtc.events.localCamera(Any(), true)
        engine.stopCamera()
        assertEquals(1, rtc.calls.count { it == "stopCamera" })
        assertNull(engine.localCamera.value)
    }

    @Test
    fun cameraCallsAfterCloseDoNothing() = runTest {
        open()
        engine.close()
        assertFalse(engine.startCamera())
        engine.stopCamera()
        engine.switchCamera()
        rtc.events.localCamera(Any(), true)
        assertNull(engine.localCamera.value)
        assertFalse(rtc.calls.any { it == "startCamera" || it == "stopCamera" })
        assertEquals(0, rtc.switches)
    }

    // Tela (extensão de transmissão do ReplayKit)

    @Test
    fun screenStartsThroughTheBridgeAndItsTrackComesByEvent() = runTest {
        open()
        assertTrue(engine.startScreen())
        val track = Any()
        rtc.events.localScreen(track)
        val handle = assertNotNull(engine.localScreen.value)
        assertSame(track, handle.native)
        assertFalse(handle.mirrored)
        assertEquals(1, rtc.calls.count { it == "startScreen" })
    }

    @Test
    fun screenThatDidNotStartIsFalseAndLeavesNoTrack() = runTest {
        open()
        rtc.screenReply = Reply(false, null)
        assertFalse(engine.startScreen())
        assertNull(engine.localScreen.value)
    }

    @Test
    fun screenEndedBySystemClearsTheTrack() = runTest {
        open()
        rtc.events.localScreen(Any())
        rtc.events.localScreen(null)
        assertNull(engine.localScreen.value)
    }

    @Test
    fun stoppingTheScreenAsksTheBridgeAndClearsTheTrack() = runTest {
        open()
        rtc.events.localScreen(Any())
        engine.stopScreen()
        assertEquals(1, rtc.calls.count { it == "stopScreen" })
        assertNull(engine.localScreen.value)
    }

    @Test
    fun cancellingTheWaitForTheScreenTellsTheBridgeToStop() = runTest {
        open()
        rtc.hold = true
        val starting = async(start = CoroutineStart.UNDISPATCHED) { engine.startScreen() }
        starting.cancel()
        assertFailsWith<CancellationException> { starting.await() }
        assertEquals(1, rtc.calls.count { it == "stopScreen" })
        // O fim tardio do pedido cancelado não muda nada.
        rtc.pending!!.finished(true, null)
        assertNull(engine.localScreen.value)
    }

    @Test
    fun screenAndCameraTracksDoNotTouchEachOther() = runTest {
        open()
        val camera = Any()
        val screen = Any()
        rtc.events.localCamera(camera, false)
        rtc.events.localScreen(screen)
        rtc.events.localCamera(null, false)
        assertNull(engine.localCamera.value)
        assertSame(screen, assertNotNull(engine.localScreen.value).native)
    }

    @Test
    fun screenCallsAfterCloseDoNothing() = runTest {
        open()
        engine.close()
        assertFalse(engine.startScreen())
        engine.stopScreen()
        rtc.events.localScreen(Any())
        assertNull(engine.localScreen.value)
        assertFalse(rtc.calls.any { it == "startScreen" || it == "stopScreen" })
    }

    @Test
    fun theSoundOfTheDeviceIsNotSupported() = runTest {
        open()
        assertFalse(engine.setDeviceAudio(true))
        assertTrue(engine.setDeviceAudio(false))
    }

    // Botão do fone

    @Test
    fun headsetButtonPressesAreForwardedUntilClose() = runTest {
        open()
        val presses = mutableListOf<Unit>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { engine.headsetButton.collect { presses += it } }
        rtc.events.headsetButton()
        runCurrent()
        assertEquals(1, presses.size)
        engine.close()
        rtc.events.headsetButton()
        runCurrent()
        assertEquals(1, presses.size)
        collector.cancel()
    }

    // Saídas de áudio

    @Test
    fun withoutAHeadsetTheCallStartsOnTheSpeaker() = runTest {
        open()
        assertEquals(listOf("earpiece", "speaker"), engine.outputs.value.map { it.id })
        assertEquals(listOf("speaker"), rtc.applied)
        assertEquals("speaker", engine.currentOutput.value?.id)
        assertEquals(AudioOutputKind.Speaker, engine.currentOutput.value?.kind)
    }

    @Test
    fun aHeadsetThatAppearsBecomesTheOutputWithItsName() = runTest {
        open()
        rtc.available += RtcRoute("bt-1", 4, " AirPods ")
        rtc.events.devicesChanged()
        assertEquals("bt-1", engine.currentOutput.value?.id)
        assertEquals("AirPods", engine.currentOutput.value?.name)
        assertEquals(AudioOutputKind.Bluetooth, engine.currentOutput.value?.kind)
        assertEquals(listOf("speaker", "bt-1"), rtc.applied)
    }

    @Test
    fun builtInOutputsNeverShowADeviceName() = runTest {
        rtc.available = listOf(RtcRoute("earpiece", 0, "iPhone"), RtcRoute("speaker", 1, "iPhone"))
        rtc.system = rtc.available[0]
        open()
        assertTrue(engine.outputs.value.all { it.name == null })
    }

    @Test
    fun aBlankDeviceNameIsDropped() = runTest {
        rtc.available += RtcRoute("usb-1", 3, "  ")
        open()
        assertNull(engine.outputs.value.first { it.id == "usb-1" }.name)
    }

    @Test
    fun theChosenOutputIsAppliedAndAnUnknownOneIsIgnored() = runTest {
        open()
        engine.selectOutput("earpiece")
        assertEquals("earpiece", engine.currentOutput.value?.id)
        engine.selectOutput("nao-existe")
        assertEquals(listOf("speaker", "earpiece"), rtc.applied)
        assertEquals("earpiece", engine.currentOutput.value?.id)
    }

    @Test
    fun anOutputTheSystemRefusesLeavesTheOneInUse() = runTest {
        open()
        rtc.applyAccepts = false
        engine.selectOutput("earpiece")
        assertEquals("speaker", engine.currentOutput.value?.id)
    }

    @Test
    fun theSystemChangingTheOutputIsMirroredWithoutApplyingAnything() = runTest {
        open()
        rtc.system = rtc.available.first { it.id == "earpiece" }
        rtc.events.currentChanged()
        assertEquals("earpiece", engine.currentOutput.value?.id)
        assertEquals(listOf("speaker"), rtc.applied)
    }

    @Test
    fun outputEventsAfterCloseAreIgnoredAndTheListsAreEmptied() = runTest {
        open()
        engine.close()
        assertTrue(engine.outputs.value.isEmpty())
        assertNull(engine.currentOutput.value)
        rtc.available += RtcRoute("bt-1", 4, null)
        rtc.events.devicesChanged()
        rtc.events.currentChanged()
        engine.selectOutput("bt-1")
        assertEquals(listOf("speaker"), rtc.applied)
        assertTrue(engine.outputs.value.isEmpty())
    }

    @Test
    fun anOutputListTheSystemDoesNotGiveLeavesNothingInUse() = runTest {
        rtc.available = emptyList()
        rtc.system = null
        open()
        assertTrue(engine.outputs.value.isEmpty())
        assertNull(engine.currentOutput.value)
        assertTrue(rtc.applied.isEmpty())
    }

    @Test
    fun theWantedOutputAlreadyInUseIsNotAppliedAgain() = runTest {
        rtc.system = rtc.available.first { it.id == "speaker" }
        open()
        assertTrue(rtc.applied.isEmpty())
        assertEquals("speaker", engine.currentOutput.value?.id)
    }

    @Test
    fun selectingAnOutputBeforeTheCallOpensDoesNothing() {
        engine.selectOutput("speaker")
        assertTrue(rtc.applied.isEmpty())
        assertNull(engine.currentOutput.value)
    }

    @Test
    fun openingTwiceStartsTheOutputsOnce() = runTest {
        open()
        open()
        assertEquals(listOf("speaker"), rtc.applied)
    }

    @Test
    fun outputEventsWhileTheCallIsStillOpeningAreIgnored() = runTest {
        rtc.hold = true
        val opening = async(start = CoroutineStart.UNDISPATCHED) { open() }
        rtc.events.devicesChanged()
        rtc.events.currentChanged()
        assertTrue(engine.outputs.value.isEmpty())
        assertTrue(rtc.applied.isEmpty())
        rtc.pending!!.finished(true, null)
        opening.await()
        assertEquals("speaker", engine.currentOutput.value?.id)
    }

    @Test
    fun closingWhileTheCallOpensStartsNoOutputs() = runTest {
        rtc.hold = true
        val opening = async(start = CoroutineStart.UNDISPATCHED) { open() }
        engine.close()
        rtc.pending!!.finished(true, null)
        opening.await()
        assertTrue(rtc.applied.isEmpty())
        assertTrue(engine.outputs.value.isEmpty())
        assertNull(engine.currentOutput.value)
    }

    @Test
    fun routeKindCodesMapToTheOutputKinds() {
        assertEquals(AudioOutputKind.Earpiece, routeKindOf(0))
        assertEquals(AudioOutputKind.Speaker, routeKindOf(1))
        assertEquals(AudioOutputKind.Wired, routeKindOf(2))
        assertEquals(AudioOutputKind.Usb, routeKindOf(3))
        assertEquals(AudioOutputKind.Bluetooth, routeKindOf(4))
        assertEquals(AudioOutputKind.HearingAid, routeKindOf(5))
        assertEquals(AudioOutputKind.Other, routeKindOf(6))
        assertEquals(AudioOutputKind.Other, routeKindOf(-1))
    }

    // Fim

    @Test
    fun closeReleasesTheBridgeOnceAndEmptiesTheState() = runTest {
        open()
        rtc.events.localCamera(Any(), true)
        rtc.events.localScreen(Any())
        rtc.events.connectionState(2)
        engine.close()
        engine.close()
        assertEquals(1, rtc.shutdowns)
        assertEquals(EngineConnection.Closed, engine.connection.value)
        assertTrue(engine.remoteVideo.value.isEmpty())
        assertNull(engine.localCamera.value)
        assertNull(engine.localScreen.value)
        rtc.events.connectionState(2)
        assertEquals(EngineConnection.Closed, engine.connection.value)
        rtc.events.remoteVideo(0, Any())
        assertTrue(engine.remoteVideo.value.isEmpty())
    }

    @Test
    fun closeWithoutOpenStillShutsTheBridgeDown() {
        engine.close()
        assertEquals(1, rtc.shutdowns)
        assertEquals(EngineConnection.Closed, engine.connection.value)
    }

    @Test
    fun eachEngineGetsItsOwnBridgeFromTheFactory() {
        var created = 0
        val factory = IosVoiceEngineFactory {
            created++
            FakeRtc()
        }
        val first = factory.create()
        val second = factory.create()
        assertEquals(2, created)
        assertFalse(first === second)
    }

    private data class Candidate(val candidate: String, val sdpMid: String?, val sdpMLineIndex: Int)

    private class Reply(val ok: Boolean, val text: String?)

    /** A ponte falsa: responde na hora (ou guarda o [RtcDone] em [pending] com [hold]) e anota o que o motor pediu. */
    private class FakeRtc : RtcBridge {
        val calls = mutableListOf<String>()
        lateinit var events: RtcEvents
        var hold = false
        var pending: RtcDone? = null

        var permissionGranted = true
        var askedCamera: Boolean? = null
        var openReply = Reply(true, null)
        var offerReply = Reply(true, "offer-sdp")
        var localReply = Reply(true, null)
        var remoteReply = Reply(true, null)
        var cameraReply = Reply(true, null)
        var screenReply = Reply(true, null)
        var opens = 0
        var openedVideoSlots = 0
        var openedAudioSlots = 0
        val openedServers = mutableListOf<IceServer>()
        val remoteCandidates = mutableListOf<Candidate>()
        val gains = mutableListOf<Pair<String, Double>>()
        val microphone = mutableListOf<Boolean>()
        var switches = 0
        var shutdowns = 0

        var available: List<RtcRoute> = listOf(RtcRoute("earpiece", 0, null), RtcRoute("speaker", 1, null))
        var system: RtcRoute? = available[0]
        var applyAccepts = true
        val applied = mutableListOf<String>()

        private fun reply(done: RtcDone, reply: Reply) {
            if (hold) pending = done else done.finished(reply.ok, reply.text)
        }

        override fun requestPermission(camera: Boolean, done: RtcDone) {
            askedCamera = camera
            done.finished(permissionGranted, null)
        }

        override fun openConnection(iceServers: List<IceServer>, videoSlots: Int, audioSlots: Int, events: RtcEvents, done: RtcDone) {
            opens++
            this.events = events
            openedServers += iceServers
            openedVideoSlots = videoSlots
            openedAudioSlots = audioSlots
            reply(done, openReply)
        }

        override fun createOffer(done: RtcDone) {
            calls += "createOffer"
            reply(done, offerReply)
        }

        override fun setLocalOffer(sdp: String, done: RtcDone) {
            calls += "setLocalOffer:$sdp"
            reply(done, localReply)
        }

        override fun setRemoteAnswer(sdp: String, done: RtcDone) {
            calls += "setRemoteAnswer"
            reply(done, remoteReply)
        }

        override fun addRemoteCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) {
            remoteCandidates += Candidate(candidate, sdpMid, sdpMLineIndex)
        }

        override fun setMicrophoneEnabled(enabled: Boolean) {
            microphone += enabled
        }

        override fun startCamera(done: RtcDone) {
            calls += "startCamera"
            reply(done, cameraReply)
        }

        override fun stopCamera(done: RtcDone) {
            calls += "stopCamera"
            done.finished(true, null)
        }

        override fun switchCamera() {
            switches++
        }

        override fun startScreen(done: RtcDone) {
            calls += "startScreen"
            reply(done, screenReply)
        }

        override fun stopScreen(done: RtcDone) {
            calls += "stopScreen"
            done.finished(true, null)
        }

        override fun setAudioGain(mid: String, gain: Double) {
            gains += mid to gain
        }

        override fun routes(): List<RtcRoute> = available.toList()

        override fun currentRoute(): RtcRoute? = system

        override fun applyRoute(id: String): Boolean {
            applied += id
            if (applyAccepts) system = available.first { it.id == id }
            return applyAccepts
        }

        override fun shutdown() {
            shutdowns++
        }
    }

    private companion object {
        /** Uma resposta do servidor com dois microfones: o `msid` de cada m-line diz qual faixa o servidor pôs nela. */
        val ANSWER = """
            v=0
            m=audio 9 UDP/TLS/RTP/SAVPF 111
            a=mid:3
            a=msid:- papo-audio-1
            m=audio 9 UDP/TLS/RTP/SAVPF 111
            a=mid:4
            a=msid:- papo-audio-2
            m=audio 9 UDP/TLS/RTP/SAVPF 111
            a=mid:5
        """.trimIndent()
    }
}
