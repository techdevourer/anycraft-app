package com.techdevourer.anycraft

import com.techdevourer.anycraft.proto.ChannelSettings
import com.techdevourer.anycraft.proto.Checksums
import com.techdevourer.anycraft.proto.Cmd
import com.techdevourer.anycraft.proto.ControllerSettings
import com.techdevourer.anycraft.proto.Frame
import com.techdevourer.anycraft.proto.FrameParser
import com.techdevourer.anycraft.proto.Frames
import com.techdevourer.anycraft.proto.MuLaw
import com.techdevourer.anycraft.proto.Preset
import com.techdevourer.anycraft.proto.Protocol
import com.techdevourer.anycraft.proto.Status
import com.techdevourer.anycraft.proto.Telemetry
import com.techdevourer.anycraft.proto.Use
import com.techdevourer.anycraft.proto.VideoAssembler
import com.techdevourer.anycraft.proto.commandPayload
import com.techdevourer.anycraft.proto.helloPayload
import com.techdevourer.anycraft.proto.inputPayload
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ProtocolTest {
    private fun hex(text: String) = text.trim().split(" ").map { it.toInt(16).toByte() }.toByteArray()

    private fun parse(bytes: ByteArray, step: Int = bytes.size): List<Frame> {
        val frames = ArrayList<Frame>()
        val parser = FrameParser { frames += it }
        bytes.toList().chunked(step).forEach { parser.feed(it.toByteArray()) }
        return frames
    }

    @Test fun checksumsMatchTheDocument() {
        val digits = "123456789".toByteArray()
        assertEquals(0xF4, Checksums.crc8(digits, 0, digits.size))
        assertEquals(0xCBF43926L, Checksums.crc32(digits))
    }

    @Test fun workedExamplesMatchTheDocument() {
        assertArrayEquals(hex("AC 55 46 01 01 00 BA 00 2C 0A DA AB"), Frames.encode(Protocol.GET, 1, byteArrayOf(0)))
        assertArrayEquals(
            hex("AC 55 43 07 04 00 C8 01 01 00 00 EF 68 53 B6"),
            Frames.encode(Protocol.CMD, 7, commandPayload(Cmd.REC, 1)),
        )
        assertArrayEquals(
            hex("AC 55 41 00 15 00 B0 02 41 6E 79 43 72 61 66 74 20 41 70 70 20 32 2E 30 00 00 00 00 74 C5 05 C4"),
            Frames.encode(Protocol.HELLO, 0, helloPayload("AnyCraft App 2.0")),
        )
        val ack = parse(hex("AC 55 07 03 04 00 A0 43 07 00 01 00 D4 B2 5A")).single()
        assertEquals(Protocol.ACK, ack.type)
        assertArrayEquals(hex("43 07 00 01"), ack.payload)
    }

    @Test fun parserSurvivesBootTextDamageAndSmallPieces() {
        val good = List(40) { Frames.encode(Protocol.LOG, it, Random(it).nextBytes(it * 50)) }
        val damaged = Frames.encode(Protocol.LOG, 99, ByteArray(300) { 0xAC.toByte() }).also { it[50] = 1 }
        val stream = "ESP-ROM:esp32c5\r\n".toByteArray() + good[0] + hex("AC 55 AC AC 55") + damaged +
            good.drop(1).reduce { a, b -> a + b }
        for (step in listOf(1, 7, 64, 1000, stream.size)) {
            assertEquals(good.indices.toList(), parse(stream, step).map { it.seq })
        }
    }

    @Test fun parserFindsEveryFrameBetweenRandomBytes() {
        val random = Random(5)
        var stream = ByteArray(0)
        repeat(200) { stream += random.nextBytes(random.nextInt(60)) + Frames.encode(2, it, random.nextBytes(120)) }
        // Enough bytes after the last frame, so that a false start cannot leave it waiting.
        stream += ByteArray(3000)
        assertEquals((0 until 200).toList(), parse(stream, 512).map { it.seq })
    }

    @Test fun sizesMatchTheDocument() {
        assertEquals(249, ChannelSettings.SIZE)
        assertEquals(249, FakeController.defaults().encode().size)
        assertEquals(33, inputPayload(0, emptyMap()).size)
        assertEquals(21, helloPayload("a name that is much too long").size)
    }

    @Test fun channelSettingsKeepEveryValue() {
        val settings = FakeController.defaults().let {
            it.withChannel(4, it.channels[4].copy(use = Use.REAR_STEER, reverse = true, trimUs = -300,
                travelUp = 150, travelDown = 0, failsafe = 2, failsafeValue = -100, speed = 1, name = "BACK 12"))
        }.copy(failsafeMs = 2000, speedLimit = 25)
        val bytes = settings.encode()
        assertEquals(settings, ChannelSettings.parse(byteArrayOf(1) + bytes))
        // Offsets from the document: channel 5 starts at 9 + 4 * 20.
        assertEquals(12, bytes[0].toInt())
        assertEquals(2000, (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8))
        assertEquals(5, bytes[89].toInt())
        assertEquals(-300, ((bytes[91].toInt() and 0xFF) or (bytes[92].toInt() shl 8)).toShort().toInt())
        assertEquals("BACK 12", String(bytes, 89 + 11, 7))
        assertNull(ChannelSettings.parse(bytes))
    }

    @Test fun controllerSettingsKeepEveryValue() {
        val settings = ControllerSettings(2, 165, true, false, 2, 63, 25, 1, 25, 100, 3, true, false, true,
            listOf(1, 2, 3, 4094, 4095, 0))
        val bytes = settings.encode()
        assertEquals(25, bytes.size)
        assertEquals(5, bytes[12].toInt())
        assertEquals(settings, ControllerSettings.parse(bytes))
    }

    @Test fun presetLabelFollowsTheChannels() {
        val tank = FakeController.defaults()
        val four = tank.withChannel(2, tank.channels[2].copy(use = Use.LEFT))
        assertEquals(Preset.CUSTOM, four.preset)
        assertEquals(Preset.TANK_4, four.withChannel(3, tank.channels[3].copy(use = Use.RIGHT)).preset)
        // CAR and BOAT use the same channels, so the chosen name has to stay.
        val boat = tank.copy(preset = Preset.BOAT, channels = tank.channels.mapIndexed { i, c ->
            if (i < 8) c.copy(use = Preset.BOAT.uses!![i]) else c
        })
        assertEquals(Preset.BOAT, boat.withChannel(0, boat.channels[0].copy(reverse = true)).preset)
    }

    @Test fun statusIsReadFromTheRightPlaces() {
        val fake = FakeController().apply { values[8] = -1000; recording = true; photos = 3 }
        val s = Status.parse(fake.statusPayload())!!
        assertTrue(s.linked && s.synced)
        assertFalse(s.on5GHz || s.aiming || s.joystickIgnored)
        assertEquals(listOf(6, -58, 19, 1, 250, -400), listOf(s.radioChannel, s.rssi, s.videoFps, s.videoLost, s.stickX, s.stickY))
        assertEquals(-1000, s.values[8])
        assertEquals(-63, s.signalDbm)
        val craft = s.craft
        assertTrue(craft.recording)
        assertEquals(listOf(1, 20, 83, 29440, 3, -63, 50), listOf(craft.sd, craft.cameraFps, craft.recordSeconds,
            craft.sdFreeMb, craft.photos, craft.rssi, craft.controlRate))
        assertEquals(1511, craft.outputs[11])
    }

    @Test fun positionAndCompassAreReadFromTheRightPlaces() {
        val fake = FakeController().apply {
            latitude = -33.8567844; longitude = 151.2152967; fixAge10 = 7; heading = 359
            compass = Telemetry.COMPASS_CALIBRATING; directions = 6; compassResult = 2; flipped = true
            declination = -127; mount = -90
        }
        val s = Status.parse(fake.statusPayload())!!
        val craft = s.craft
        assertTrue(craft.hasFix)
        assertEquals(-33.8567844, craft.latitude, 1e-7)
        assertEquals(151.2152967, craft.longitude, 1e-7)
        assertEquals(40L, s.craftAgeMs)
        assertEquals(700L, craft.fixAgeMs)
        assertEquals(listOf(9, 3, -12, 9, 359), listOf(craft.satellites, craft.accuracyM, craft.altitudeM, craft.speedKmh, craft.heading))
        assertEquals(listOf(2, 6, 2, 98, -127, -90), listOf(craft.compass, craft.compassDirections, craft.compassResult,
            craft.compassStrength, craft.declination, craft.compassMount))
        assertTrue(craft.compassFlipped)
        assertFalse(craft.compassCalibrated)

        val nothing = Status.parse(FakeController().apply { craftAgeMs = 65535 }.statusPayload())!!
        assertNull(nothing.craftAgeMs)
        assertNull(nothing.craft.fixAgeMs)
        assertNull(nothing.craft.heading)
    }

    @Test fun infoSaysWhichChannelsCanBeEsc() {
        val fake = FakeController()
        val session = Session({}, {}, { _, _, _ -> 0.0 }, { 0 })
        session.attach(fake)
        fake.deliver(session)
        val info = session.state.value.info!!
        assertTrue(info.compatible)
        assertEquals("AnyCraftTX 2.0", info.firmware)
        assertFalse(info.canBeEsc(10))
        assertTrue(info.canBeEsc(9) && info.canBeEsc(11))
    }

    @Test fun picturesArePutTogetherAndBadOnesDropped() {
        val shown = ArrayList<ByteArray>()
        val assembler = VideoAssembler { shown += it }
        val fake = FakeController()
        fun pieces(number: Int, picture: ByteArray) = fake.pictureFrames(number, picture).map { parse(it).single().payload }
        val pictures = List(6) { Random(it).nextBytes(9_000 + it * 1400) }

        pieces(65534, pictures[0]).forEach(assembler::feed)
        pieces(65535, pictures[1]).filterIndexed { i, _ -> i != 2 }.forEach(assembler::feed) // one piece lost
        pieces(0, pictures[2]).shuffled(Random(1)).forEach(assembler::feed)
        assembler.feed(pieces(65535, pictures[1])[2]) // the lost piece turns up too late
        pieces(1, pictures[3]).map { it.copyOf() }.onEach { it[20] = (it[20] + 1).toByte() }.forEach(assembler::feed) // damaged
        pieces(2, pictures[4]).flatMap { listOf(it, it) }.forEach(assembler::feed) // every piece twice
        pieces(2, pictures[4]).forEach(assembler::feed) // and once more
        pieces(40000, pictures[5]).forEach(assembler::feed) // the craft restarted

        assertEquals(listOf(0, 2, 4, 5), shown.map { picture -> pictures.indexOfFirst { it.contentEquals(picture) } })
    }

    @Test fun muLawMatchesTheStandard() {
        val p = byteArrayOf(0, 0, 1, 0, 0xFF.toByte(), 0x7F, 0x80.toByte(), 0x00, 0xF0.toByte())
        assertEquals(listOf(0, 0, 32124, -32124, 120), MuLaw.decode(p)!!.map { it.toInt() })
        assertNull(MuLaw.decode(p.copyOf().also { it[2] = 9 }))
    }
}
