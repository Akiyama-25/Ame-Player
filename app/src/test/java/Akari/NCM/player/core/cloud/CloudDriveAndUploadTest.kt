package Akari.NCM.player.core.cloud

import Akari.NCM.player.api.CloudUploadApiGateway
import Akari.NCM.player.api.NosCloudTransport
import Akari.NCM.player.data.Rc4Engine
import Akari.NCM.player.data.cloud.CloudStreamHasher
import Akari.NCM.player.data.cloud.CloudUploadManager
import Akari.NCM.player.data.cloud.CloudUploadSource
import Akari.NCM.player.data.cloud.PreparedUploadStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudDriveAndUploadTest {

    @Test
    fun parsesCloudListRespectingMatchedVsUnmatchedMetadataRules() {
        val raw = """
            {
              "code": 200,
              "count": 2,
              "size": 1073741824,
              "maxSize": 107374182400,
              "hasMore": false,
              "data": [
                {
                  "songId": 50001,
                  "songName": "已匹配曲目",
                  "artist": "未知上传歌手",
                  "album": "未知上传专辑",
                  "bitrate": 999,
                  "fileSize": 31457280,
                  "fileName": "matched.flac",
                  "addTime": 1735000000000,
                  "matchType": "matched",
                  "simpleSong": {
                    "id": 186016,
                    "name": "晴天",
                    "dt": 269000,
                    "mv": 54321,
                    "ar": [ { "id": 6452, "name": "周杰伦" } ],
                    "al": { "id": 18905, "name": "叶惠美", "picUrl": "http://example.com/real.jpg" }
                  }
                },
                {
                  "songId": 50002,
                  "songName": "私有录音",
                  "artist": "自制歌手",
                  "album": "Demo 专辑",
                  "bitrate": 320,
                  "fileSize": 5242880,
                  "fileName": "demo.mp3",
                  "addTime": 1735000001000,
                  "matchType": "unmatched",
                  "simpleSong": {
                    "id": 50002,
                    "dt": 180000,
                    "ar": [],
                    "al": { "id": 0, "name": "", "picUrl": "http://example.com/placeholder.jpg" }
                  }
                }
              ]
            }
        """.trimIndent()

        val page = CloudDriveParser.parseCloudListResponse(raw)
        assertEquals(2, page.songs.size)
        assertEquals(1073741824L, page.quota.usedBytes)
        assertEquals(107374182400L, page.quota.maxBytes)

        val matched = page.songs[0]
        assertFalse(matched.isUnmatched)
        assertEquals(50001L, matched.cloudFileId)
        assertEquals(186016L, matched.playSongId)
        assertEquals("周杰伦", matched.artist)
        assertEquals("叶惠美", matched.album)
        assertEquals("https://example.com/real.jpg", matched.coverUrl)
        assertEquals(54321L, matched.mvId)

        val unmatched = page.songs[1]
        assertTrue(unmatched.isUnmatched)
        assertEquals(50002L, unmatched.cloudFileId)
        assertEquals(50002L, unmatched.playSongId)
        assertEquals("自制歌手", unmatched.artist)
        assertEquals("Demo 专辑", unmatched.album)
        assertNull(unmatched.coverUrl)
        assertTrue(unmatched.toPlayableMedia().isCloudDrive)
        assertTrue(unmatched.toPlayableMedia().isCloudUnmatched)
    }

    @Test
    fun estimatesDurationForMetadataFreeUnmatchedCloudSongWhenDtIsZero() {
        val raw = """
            {
              "code": 200,
              "count": 1,
              "size": 8000000,
              "maxSize": 107374182400,
              "hasMore": false,
              "data": [
                {
                  "songId": 50003,
                  "songName": "クリスタルスノウCrystal Snow",
                  "artist": "",
                  "album": "",
                  "bitrate": 320,
                  "fileSize": 8000000,
                  "fileName": "crystal_snow.aac",
                  "addTime": 1735000002000,
                  "matchType": "unmatched",
                  "simpleSong": {
                    "id": 50003,
                    "dt": 0,
                    "ar": [],
                    "al": { "id": 0, "name": "", "picUrl": "" }
                  }
                }
              ]
            }
        """.trimIndent()

        val page = CloudDriveParser.parseCloudListResponse(raw)
        val song = page.songs.single()
        assertTrue(song.isUnmatched)
        assertEquals("未知歌手", song.artist)
        assertEquals(200_000L, song.durationMs)
        assertEquals(200_000L, song.toPlayableMedia().durationMs)
    }

    @Test
    fun parsesHexStringUploadCheckSongIdAndOriginalDownloadResponse() {
        val checkRaw = """{"code":200,"songId":"abcdef0123456789deadbeef","needUpload":false}"""
        val check = CloudDriveParser.parseUploadCheckResponse(checkRaw)
        assertEquals("abcdef0123456789deadbeef", check.songId)
        assertFalse(check.needUpload)

        val originalRaw = """{"code":200,"name":"track.flac","size":42000000,"url":"https://cdn.example.com/track.flac"}"""
        val (code, file) = CloudDriveParser.parseOriginalFileResponse(originalRaw)
        assertEquals(200, code)
        assertEquals("flac", file?.extension)
        assertEquals("https://cdn.example.com/track.flac", file?.url)
    }

    @Test
    fun streamingNcmDecryptorRecoversExactPlaintextAudioAndMd5() {
        val plainFlac = ("fLaC" + "0123456789ABCDEF".repeat(256)).toByteArray(Charsets.UTF_8)
        val syntheticNcm = buildSyntheticNcmBytes(
            plainAudio = plainFlac,
            metaJson = """{"musicId":186016,"musicName":"晴天","artist":[["周杰伦",6452]],"album":"叶惠美","format":"flac","duration":269000}"""
        )

        assertTrue(CloudStreamHasher.hasNcmMagic(ByteArrayInputStream(syntheticNcm)))

        val (header, decStream) = CloudStreamHasher.openNcmDecryptedStream(ByteArrayInputStream(syntheticNcm))
        val decryptedBytes = decStream.use { it.readBytes() }
        assertArrayEquals(plainFlac, decryptedBytes)
        assertEquals("晴天", header.metadata.musicName)
        assertEquals(listOf("周杰伦"), header.metadata.artists)
        assertEquals("flac", header.metadata.format)

        val (_, streamForHash) = CloudStreamHasher.openNcmDecryptedStream(ByteArrayInputStream(syntheticNcm))
        val (actualMd5, actualLen) = streamForHash.use { CloudStreamHasher.computeMd5AndLength(it) }
        val expectedMd5 = MessageDigest.getInstance("MD5").digest(plainFlac)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals(plainFlac.size.toLong(), actualLen)
        assertEquals(expectedMd5, actualMd5)
    }

    @Test
    fun uploadManagerHandlesInstantUploadAndStageLevelRetry() = runBlocking {
        val dispatcher = Dispatchers.Unconfined
        val scope = CoroutineScope(SupervisorJob() + dispatcher)

        // 1. Instant upload (needUpload = false) skips NOS entirely
        var nosUploadCount = 0
        var checkCalls = 0
        var tokenCalls = 0
        var publishedId: String? = null

        val fakeGateway = object : CloudUploadApiGateway {
            var returnNeedUpload = false
            override suspend fun checkUpload(md5: String, fileSize: Long, bitrateBps: Int): CloudUploadCheckResult {
                checkCalls++
                return CloudUploadCheckResult(songId = "hex_song_id_1", needUpload = returnNeedUpload)
            }
            override suspend fun allocNosToken(ext: String, filename: String, md5: String): CloudNosTokenResult {
                tokenCalls++
                return CloudNosTokenResult(
                    bucket = "jd-musicrep-privatecloud-audio-public",
                    token = "tok_$tokenCalls",
                    objectKey = "obj/key_$tokenCalls",
                    resourceId = 999L
                )
            }
            override suspend fun registerCloudInfo(
                md5: String,
                checkedSongId: String,
                fileName: String,
                songTitle: String,
                artist: String,
                album: String,
                bitrateBps: Int,
                resourceId: Long
            ): String = "registered_888"

            override suspend fun publishCloudSong(registeredSongId: String) {
                publishedId = registeredSongId
            }
        }

        val fakeNos = object : NosCloudTransport {
            var failNextUpload = false
            override suspend fun fetchUploadHosts(bucket: String): List<String> = listOf("https://nos.example.com")
            override suspend fun uploadStream(
                host: String,
                bucket: String,
                objectKey: String,
                token: String,
                md5: String,
                mimeType: String,
                contentLength: Long,
                openStream: () -> InputStream,
                onProgress: (Float) -> Unit
            ) {
                nosUploadCount++
                if (failNextUpload) {
                    failNextUpload = false
                    throw IOException("transient network drop")
                }
                openStream().use { it.readBytes() }
                onProgress(1f)
            }
        }

        val manager = CloudUploadManager(
            context = null,
            apiGateway = fakeGateway,
            nosTransport = fakeNos,
            ioDispatcher = dispatcher,
            scope = scope
        )

        val payload = "hello-flac".toByteArray()
        var prepareCalls = 0
        fun makeSource(key: String) = object : CloudUploadSource {
            override val key: String = key
            override val displayName: String = "TestTrack"
            override val isNcmCandidate: Boolean = true
            override fun prepareStream(): PreparedUploadStream {
                prepareCalls++
                return PreparedUploadStream(
                    md5 = "0123456789abcdef0123456789abcdef",
                    contentLength = payload.size.toLong(),
                    metadata = CloudUploadMetadata(
                        title = "TestTrack",
                        artist = "Artist",
                        album = "Album",
                        uploadFileName = "TestTrack.flac",
                        extension = "flac",
                        mimeType = "audio/flac",
                        isNcmDecrypted = true
                    )
                )
            }
            override fun openUploadStream(): InputStream = ByteArrayInputStream(payload)
        }

        // Instant upload test
        assertEquals(1, manager.enqueueSources(listOf(makeSource("src://1"))))
        manager.isRunning.first { !it }
        val firstTask = manager.tasks.value.single()
        assertEquals(CloudUploadStatus.SUCCESS, firstTask.status)
        assertTrue(firstTask.instantUploaded)
        assertTrue(firstTask.isNcmDecrypted)
        assertEquals(0, nosUploadCount)
        assertEquals("registered_888", publishedId)

        // Full upload with failure then stage-level retry
        fakeGateway.returnNeedUpload = true
        fakeNos.failNextUpload = true
        prepareCalls = 0
        checkCalls = 0
        tokenCalls = 0

        assertEquals(1, manager.enqueueSources(listOf(makeSource("src://2"))))
        manager.isRunning.first { !it }
        val failedTask = manager.tasks.value.first { it.sourceKey == "src://2" }
        assertEquals(CloudUploadStatus.FAILED, failedTask.status)
        assertEquals(1, prepareCalls)
        assertEquals(1, checkCalls)
        assertEquals(1, tokenCalls)

        // Retry should NOT re-run prepareStream or checkUpload, but MUST allocate a fresh NOS token
        assertTrue(manager.retryTask(failedTask.id))
        manager.isRunning.first { !it }
        val retriedTask = manager.tasks.value.first { it.sourceKey == "src://2" }
        assertEquals(CloudUploadStatus.SUCCESS, retriedTask.status)
        assertEquals(1, prepareCalls)
        assertEquals(1, checkCalls)
        assertEquals(2, tokenCalls)
        assertEquals(2, nosUploadCount)
    }

    private fun buildSyntheticNcmBytes(plainAudio: ByteArray, metaJson: String): ByteArray {
        val coreKey = hexToBytes("687A4852416D736F356B496E62617857")
        val metaKey = hexToBytes("2331346C6A6B5F215C5D2630553C2728")

        fun aesEcbEncrypt(data: ByteArray, key: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
            return cipher.doFinal(data)
        }

        fun uint32LE(value: Int): ByteArray =
            ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

        val rc4Key = "synthetic-rc4-key-123456".toByteArray(Charsets.UTF_8)
        val keyPlain = "neteasecloudmusic".toByteArray(Charsets.UTF_8) + rc4Key
        val keyEnc = aesEcbEncrypt(keyPlain, coreKey).map { (it.toInt() xor 0x64).toByte() }.toByteArray()

        val metaAes = aesEcbEncrypt("music:$metaJson".toByteArray(Charsets.UTF_8), metaKey)
        val metaB64 = ("163 key(Don't modify):" + Base64.getEncoder().encodeToString(metaAes)).toByteArray(Charsets.UTF_8)
        val metaEnc = metaB64.map { (it.toInt() xor 0x63).toByte() }.toByteArray()

        val keyBox = Rc4Engine.buildKeyBox(rc4Key)
        val audioEnc = ByteArray(plainAudio.size) { i ->
            ((plainAudio[i].toInt() and 0xff) xor keyBox[i and 0xff]).toByte()
        }

        return ByteArrayOutputStream().apply {
            write("CTENFDAM".toByteArray(Charsets.UTF_8))
            write(byteArrayOf(0, 0))
            write(uint32LE(keyEnc.size))
            write(keyEnc)
            write(uint32LE(metaEnc.size))
            write(metaEnc)
            write(ByteArray(5)) // CRC32 + gap
            write(uint32LE(0)) // imageFrameSize
            write(uint32LE(0)) // imageSize
            write(audioEnc)
        }.toByteArray()
    }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i ->
            ((Character.digit(hex[i * 2], 16) shl 4) + Character.digit(hex[i * 2 + 1], 16)).toByte()
        }
}
