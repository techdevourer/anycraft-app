package com.techdevourer.anycraft

import com.techdevourer.anycraft.proto.Cmd
import com.techdevourer.anycraft.proto.Compass
import com.techdevourer.anycraft.proto.Preset
import com.techdevourer.anycraft.proto.Protocol
import com.techdevourer.anycraft.proto.Telemetry
import com.techdevourer.anycraft.proto.Use
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTest {
    private var now = 0L
    private val pictures = ArrayList<ByteArray>()
    private val fake = FakeController()
    private val session = Session({ pictures += it }, {}, { _, _, _ -> 3.42 }, { now })
    private val state get() = session.state.value

    private fun run(ms: Long, status: Boolean = true) {
        repeat((ms / Session.TICK_MS).toInt()) {
            now += Session.TICK_MS
            if (status && now % 100 == 0L) fake.sendStatus()
            fake.deliver(session)
            session.tick()
            fake.deliver(session)
        }
    }

    @Test fun connectsAndKeepsTheLinkAlive() {
        session.attach(fake)
        run(1000)
        assertTrue(state.ready && state.linked)
        assertNotNull(state.settings)
        assertNotNull(state.controller)
        assertEquals(20, fake.inputs.size)
    }

    @Test fun asksAgainWhenTheControllerIsStillStarting() {
        fake.mute = true
        session.attach(fake)
        run(2500, status = false)
        assertFalse(state.ready)
        fake.mute = false
        run(1000, status = false)
        assertTrue(state.ready)
    }

    @Test fun noticesASilentController() {
        session.attach(fake)
        run(500)
        fake.mute = true
        run(2000, status = false)
        assertFalse(state.ready)
        assertTrue(state.plugged)
        fake.mute = false
        run(1200)
        assertTrue(state.ready)
    }

    @Test fun otherFirmwareIsNamedAndGetsNoSettings() {
        fake.proto = 3
        session.attach(fake)
        run(3000)
        assertTrue(state.wrongFirmware!!.contains("app is older"))
        assertFalse(state.ready)
        assertEquals(listOf(Protocol.HELLO), fake.received.map { it.type })
    }

    @Test fun firstFirmwareVersionIsToldToUpdate() {
        fake.proto = 1
        session.attach(fake)
        run(1000)
        assertTrue(state.wrongFirmware!!.contains("Flash the newest AnyCraftTX"))
        assertFalse(state.ready)
    }

    @Test fun compassCalibrationIsReported() {
        fake.compass = Telemetry.COMPASS_OK
        session.attach(fake)
        run(200)
        fun calibrate(directions: Int, end: Int): String? {
            session.compass(Compass.CALIBRATE)
            run(300)
            assertEquals(Telemetry.COMPASS_CALIBRATING, state.craft!!.compass)
            fake.directions = directions
            session.compass(end)
            run(300)
            return session.notice.value?.text.also { session.clearNotice(session.notice.value!!.id) }
        }
        assertTrue(calibrate(4, Compass.SAVE)!!.startsWith("Not enough turning"))
        assertTrue(calibrate(12, Compass.SAVE)!!.endsWith("is saved"))
        assertTrue(state.craft!!.compassCalibrated)
        assertTrue(calibrate(12, Compass.SAVE)!!.endsWith("is saved"))
        assertTrue(calibrate(3, Compass.CANCEL)!!.endsWith("was stopped"))
    }

    @Test fun compassMountingValuesArriveWithTheirSign() {
        fake.compass = Telemetry.COMPASS_OK
        session.attach(fake)
        run(200)
        for (degrees in listOf(-180, -90, -1, 0, 90, 180)) {
            session.compass(Compass.MOUNT, degrees)
            run(200)
            assertEquals(degrees, state.craft!!.compassMount)
        }
        // Upside down turns over each time, so a lost answer must not send it twice.
        fake.mute = true
        session.compass(Compass.FLIP)
        run(3000)
        assertEquals(1, fake.commands(Cmd.COMPASS).count { it.payload[1].toInt() == Compass.FLIP })
    }

    @Test fun craftLearnsTrueNorthOnceItKnowsWhereItIs() {
        fake.compass = Telemetry.COMPASS_OK
        fake.gps = Telemetry.GPS_NO_FIX
        session.attach(fake)
        run(2000)
        assertEquals(0, fake.commands(Cmd.COMPASS).size)
        fake.gps = Telemetry.GPS_2D
        run(5000)
        assertEquals(34, fake.declination)
        run(200_000)
        assertEquals(1, fake.commands(Cmd.COMPASS).size)
    }

    @Test fun compassNeedsTheCraft() {
        fake.linked = false
        session.attach(fake)
        run(200)
        session.compass(Compass.NOSE_IS_NORTH)
        run(200)
        assertEquals("The craft is not connected", session.notice.value!!.text)
    }

    @Test fun aimingIsSentWhileMovingThenLeftToTheController() {
        session.attach(fake)
        run(200)
        session.aim(Use.TILT, 1500)
        assertEquals(1000, state.values[8])
        run(100)
        assertEquals(1000, fake.values[8])
        run(500)
        fake.values[8] = 200 // the joystick's camera mode moves it now
        run(200)
        assertEquals(200, fake.values[8])
        assertEquals(200, state.values[8])
    }

    @Test fun holdButtonsFollowTheFingerAndStopInTheBackground() {
        session.attach(fake)
        run(100)
        session.setHeld(11, true)
        run(100)
        assertEquals(1 shl 11, fake.inputs.last().payload.let { (it[5].toInt() and 0xFF) or ((it[6].toInt() and 0xFF) shl 8) })
        session.setActive(false)
        val sent = fake.inputs.size
        run(1000)
        assertEquals(sent, fake.inputs.size)
        session.setActive(true)
        run(100)
        assertEquals(0, fake.inputs.last().payload[6].toInt())
        assertTrue(state.ready)
    }

    @Test fun manyEditsBecomeFewMessagesAndTheLastOneWins() {
        session.attach(fake)
        run(100)
        for (trim in 1..40) {
            session.editSettings { it.withChannel(8, it.channels[8].copy(trimUs = trim)) }
            assertEquals(trim, state.settings!!.channels[8].trimUs)
            run(50)
        }
        run(500)
        assertEquals(40, fake.settings.channels[8].trimUs)
        assertEquals(40, state.settings!!.channels[8].trimUs)
        assertTrue(fake.received.count { it.type == Protocol.SET_CHANNELS } in 5..12)
    }

    @Test fun aLostSettingIsSentAgain() {
        session.attach(fake)
        run(100)
        fake.mute = true
        session.editController { it.copy(band = 2) }
        run(500)
        fake.mute = false
        assertEquals(0, fake.controller.band)
        run(1500)
        assertEquals(2, fake.controller.band)
        assertEquals(2, state.controller!!.band)
        assertNull(session.notice.value)
    }

    @Test fun aSettingThatNeverArrivesIsUndone() {
        session.attach(fake)
        run(100)
        fake.mute = true
        session.editController { it.copy(band = 2) }
        run(4000)
        assertEquals(0, state.controller!!.band)
        assertTrue(session.notice.value!!.text.contains("did not save"))
    }

    @Test fun presetKeepsAnEditMadeJustBefore() {
        session.attach(fake)
        run(100)
        session.editSettings { it.copy(turnMix = 33) }
        session.applyPreset(Preset.CAR_4WS)
        run(300)
        assertEquals(33, fake.settings.turnMix)
        assertEquals(Preset.CAR_4WS, state.settings!!.preset)
        assertEquals(listOf(Use.STEER, Use.THROTTLE, Use.REAR_STEER, Use.OFF), state.settings!!.channels.take(4).map { it.use })
    }

    @Test fun recordingAndPhotos() {
        session.attach(fake)
        run(100)
        session.toggleRecording()
        run(200)
        assertTrue(fake.recording && state.craft!!.recording)
        session.toggleRecording()
        run(200)
        assertFalse(fake.recording)
        session.takePhoto()
        run(200)
        assertTrue(session.notice.value!!.text.startsWith("Photo saved"))
        fake.sd = 0
        run(200)
        session.toggleRecording()
        assertFalse(fake.recording)
        assertTrue(session.notice.value!!.text.contains("SD card"))
    }

    @Test fun aPhotoIsNeverTakenTwice() {
        session.attach(fake)
        run(100)
        fake.mute = true
        session.takePhoto()
        run(3000)
        assertEquals(1, fake.commands(Cmd.PHOTO).size)
    }

    @Test fun switchesAreRepeatedUntilAnswered() {
        session.attach(fake)
        run(100)
        fake.mute = true
        session.setSwitch(10, true)
        run(300)
        assertEquals(0, fake.values[10])
        fake.mute = false
        run(1000)
        assertEquals(1, fake.values[10])
        assertEquals(1, state.values[10])
    }

    @Test fun videoGoesLiveAndTimesOut() {
        session.attach(fake)
        run(100)
        val jpeg = ByteArray(20_000) { it.toByte() }
        fake.pictureFrames(1, jpeg).forEach { session.onBytes(it, it.size) }
        run(100)
        assertTrue(state.videoLive)
        assertEquals(1, pictures.size)
        run(2000)
        assertFalse(state.videoLive)
    }

    @Test fun unpluggingClearsEverything() {
        session.attach(fake)
        run(200)
        assertFalse(session.detach(FakeController()))
        assertTrue(session.detach(fake))
        assertEquals(CraftState(), state)
        run(500)
        assertEquals(CraftState(), state)
    }
}
