package Akari.NCM.player.data

import Akari.NCM.player.api.NcmApi
import Akari.NCM.player.api.ResolvedSongUrl
import Akari.NCM.player.core.AppLogger
import Akari.NCM.player.core.AudioFormat
import Akari.NCM.player.core.LyricSource
import Akari.NCM.player.core.NcmArtistBrief
import Akari.NCM.player.core.PlayableMedia
import Akari.NCM.player.core.PlaylistSourceType
import Akari.NCM.player.core.QualityLevel
import Akari.NCM.player.ui.component.EmbedMetadataSheetContent
import Akari.NCM.player.ui.component.SongActionSheetContent
import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioMetadataEmbedderTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var workDir: File

    private val sampleCoverPng: ByteArray = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x02, 0x00, 0x00, 0x00, 0x90.toByte(), 0x77, 0x53, 0xDE.toByte()
    )

    private val sampleMetadata = EmbeddedNcmMetadata(
        songId = 186016L,
        title = "晴天",
        artists = listOf(
            NcmArtistBrief(id = 6452L, name = "周杰伦"),
            NcmArtistBrief(id = 9999L, name = "合作音乐人")
        ),
        album = "叶惠美",
        albumId = 18905L,
        coverUrl = "https://p1.music.126.net/test-cover/18905.jpg",
        durationMs = 269000L,
        lyrics = "[00:01.00]故事的小黄花\n[00:05.00]从出生那年就飘着",
        translatedLyrics = "[00:01.00]The little yellow flower\n[00:05.00]Floating since the year I was born"
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ncm_user_session", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "custom_playlists.json").delete()
        File(context.filesDir, "downloaded_tracks.json").delete()
        AppLogger.init(context)
        workDir = File(context.cacheDir, "embed_unit_tests").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @Test
    fun testFlacEmbedAndRead_roundTripPreservesAudioFramesAndUnrelatedTags() {
        val audioPayload = byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x18, 0x11, 0x22, 0x33, 0x44, 0x55)
        val flacFile = File(workDir, "sample.flac").apply {
            writeBytes(buildSyntheticFlacWithVorbis(audioPayload, listOf("REPLAYGAIN_TRACK_GAIN" to "-5.20 dB")))
        }

        val embeddedOk = AudioMetadataEmbedder.embedMetadataIntoFile(
            file = flacFile,
            extension = "flac",
            metadata = sampleMetadata,
            coverBytes = sampleCoverPng
        )
        assertTrue("FLAC metadata embed should succeed", embeddedOk)

        // 1. Read back NCM UID + full metadata
        val parsed = AudioMetadataEmbedder.readEmbeddedNcmMetadata(flacFile)
        assertNotNull(parsed)
        assertEquals(sampleMetadata.songId, parsed!!.songId)
        assertEquals(sampleMetadata.title, parsed.title)
        assertEquals(sampleMetadata.album, parsed.album)
        assertEquals(sampleMetadata.albumId, parsed.albumId)
        assertEquals(sampleMetadata.artists, parsed.artists)
        assertEquals(sampleMetadata.coverUrl, parsed.coverUrl)
        assertEquals(sampleMetadata.durationMs, parsed.durationMs)
        assertEquals(sampleMetadata.lyrics, parsed.lyrics)
        assertEquals(sampleMetadata.translatedLyrics, parsed.translatedLyrics)

        // 2. Verify LocalMediaMetadataHelper extracts embedded lyrics and cover bytes cleanly
        val uri = Uri.fromFile(flacFile)
        assertEquals(sampleMetadata.lyrics, LocalMediaMetadataHelper.extractEmbeddedLyrics(context, uri, isNcm = false))
        assertArrayEquals(sampleCoverPng, LocalMediaMetadataHelper.extractEmbeddedCoverBytes(context, uri, isNcm = false))

        // 3. Verify unrelated tag (REPLAYGAIN_TRACK_GAIN) and audio payload bytes are preserved intact
        val rawText = String(flacFile.readBytes(), Charsets.ISO_8859_1)
        assertTrue("Existing ReplayGain tag must be preserved", rawText.contains("REPLAYGAIN_TRACK_GAIN=-5.20 dB"))
        assertTrue("Official 163 key comment must be embedded", rawText.contains("163 key(Don't modify):"))
        val rawBytes = flacFile.readBytes()
        val tail = rawBytes.copyOfRange(rawBytes.size - audioPayload.size, rawBytes.size)
        assertArrayEquals("Trailing FLAC audio frames must remain byte-for-byte identical", audioPayload, tail)
    }

    @Test
    fun testMp3EmbedAndRead_roundTripPreservesMpegFramesAndCustomTxxx() {
        val mpegPayload = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06)
        val mp3File = File(workDir, "sample.mp3").apply {
            writeBytes(mpegPayload)
        }

        val embeddedOk = AudioMetadataEmbedder.embedMetadataIntoFile(
            file = mp3File,
            extension = "mp3",
            metadata = sampleMetadata,
            coverBytes = sampleCoverPng
        )
        assertTrue("MP3 ID3v2.3 metadata embed should succeed", embeddedOk)

        val parsed = AudioMetadataEmbedder.readEmbeddedNcmMetadata(mp3File)
        assertNotNull(parsed)
        assertEquals(sampleMetadata.songId, parsed!!.songId)
        assertEquals(sampleMetadata.title, parsed.title)
        assertEquals(sampleMetadata.album, parsed.album)
        assertEquals(sampleMetadata.albumId, parsed.albumId)
        assertEquals(sampleMetadata.artists, parsed.artists)
        assertEquals(sampleMetadata.lyrics, parsed.lyrics)
        assertEquals(sampleMetadata.translatedLyrics, parsed.translatedLyrics)

        val uri = Uri.fromFile(mp3File)
        assertEquals(sampleMetadata.lyrics, LocalMediaMetadataHelper.extractEmbeddedLyrics(context, uri, isNcm = false))
        assertArrayEquals(sampleCoverPng, LocalMediaMetadataHelper.extractEmbeddedCoverBytes(context, uri, isNcm = false))

        val rawBytes = mp3File.readBytes()
        val tail = rawBytes.copyOfRange(rawBytes.size - mpegPayload.size, rawBytes.size)
        assertArrayEquals("MPEG audio frames must remain byte-for-byte identical", mpegPayload, tail)
    }

    @Test
    fun testM4aEmbedAndRead_adjustsStcoChunkOffsetAndRoundTripsMetadataAndCover() {
        val mdatPayload = "M4A_AUDIO_PAYLOAD_1234567890".toByteArray(Charsets.US_ASCII)
        val (m4aBytes, originalChunkOffset) = buildSyntheticM4a(mdatPayload)
        val m4aFile = File(workDir, "sample.m4a").apply {
            writeBytes(m4aBytes)
        }

        val embeddedOk = AudioMetadataEmbedder.embedMetadataIntoFile(
            file = m4aFile,
            extension = "m4a",
            metadata = sampleMetadata,
            coverBytes = sampleCoverPng
        )
        assertTrue("M4A metadata embed should succeed", embeddedOk)

        val parsed = AudioMetadataEmbedder.readEmbeddedNcmMetadata(m4aFile)
        assertNotNull(parsed)
        assertEquals(sampleMetadata.songId, parsed!!.songId)
        assertEquals(sampleMetadata.title, parsed.title)
        assertEquals(sampleMetadata.album, parsed.album)
        assertEquals(sampleMetadata.albumId, parsed.albumId)
        assertEquals(sampleMetadata.artists, parsed.artists)
        assertEquals(sampleMetadata.lyrics, parsed.lyrics)
        assertEquals(sampleMetadata.translatedLyrics, parsed.translatedLyrics)

        val uri = Uri.fromFile(m4aFile)
        assertEquals(sampleMetadata.lyrics, LocalMediaMetadataHelper.extractEmbeddedLyrics(context, uri, isNcm = false))
        assertArrayEquals(sampleCoverPng, LocalMediaMetadataHelper.extractEmbeddedCoverBytes(context, uri, isNcm = false))

        // Verify stco chunk offset was updated to still point directly at mdatPayload
        val updatedBytes = m4aFile.readBytes()
        val newChunkOffset = findFirstStcoOffset(updatedBytes)
        assertTrue("stco offset should increase when moov grows before mdat", newChunkOffset > originalChunkOffset)
        val sliceAtNewOffset = updatedBytes.copyOfRange(newChunkOffset, newChunkOffset + mdatPayload.size)
        assertArrayEquals("Updated stco offset must point to exact start of mdat payload", mdatPayload, sliceAtNewOffset)
    }

    @Test
    fun testAudioDownloadManager_embedsUidLyricsArtistsAlbumAndCoverOnDownload() = runBlocking {
        val srcFlac = File(workDir, "download_src.flac").apply {
            writeBytes(buildSyntheticFlacWithVorbis(byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x18, 0xAA.toByte(), 0xBB.toByte())))
        }
        val downloadsDir = File(workDir, "downloads").apply { mkdirs() }
        val sessionManager = UserSessionManager(context)
        val playlistManager = PlaylistManager(context)
        val ncmApi = NcmApi(sessionManager)

        val onlineSong = PlayableMedia.Online(
            id = sampleMetadata.songId.toString(),
            title = sampleMetadata.title,
            artist = sampleMetadata.artistDisplay,
            album = sampleMetadata.album,
            coverUrl = sampleMetadata.coverUrl,
            durationMs = sampleMetadata.durationMs,
            albumId = sampleMetadata.albumId,
            artistsList = sampleMetadata.artists
        )

        val manager = AudioDownloadManager(
            context = context,
            ncmApi = ncmApi,
            sessionManager = sessionManager,
            playlistManager = playlistManager,
            downloadsDirOverride = downloadsDir,
            songUrlResolver = { _, q ->
                ResolvedSongUrl(
                    url = Uri.fromFile(srcFlac).toString(),
                    bitrate = 950,
                    sampleRate = 44100,
                    formatType = "flac",
                    level = q.value,
                    size = srcFlac.length(),
                    isFreeTrial = false
                )
            },
            metadataEnricher = { sampleMetadata to sampleCoverPng }
        )

        val res = manager.downloadSongBlocking(onlineSong, QualityLevel.LOSSLESS)
        assertTrue("Download should succeed: ${res.exceptionOrNull()}", res.isSuccess)
        val record = res.getOrThrow()
        assertTrue("Record should flag embedded NCM metadata", record.hasEmbeddedNcmMetadata)
        assertEquals(sampleMetadata.albumId, record.albumId)
        assertEquals(sampleMetadata.artists, record.artistsList)

        val downloadedFile = File(record.filePath)
        assertTrue(downloadedFile.exists())

        // Verify downloaded file embeds UID, artists+UIDs, album+UID, lyrics+translation, cover
        val parsed = AudioMetadataEmbedder.readEmbeddedNcmMetadata(downloadedFile)
        assertNotNull(parsed)
        assertEquals(sampleMetadata.songId, parsed!!.songId)
        assertEquals(sampleMetadata.albumId, parsed.albumId)
        assertEquals(sampleMetadata.artists, parsed.artists)
        assertEquals(sampleMetadata.lyrics, parsed.lyrics)
        assertEquals(sampleMetadata.translatedLyrics, parsed.translatedLyrics)
        assertArrayEquals(
            sampleCoverPng,
            LocalMediaMetadataHelper.extractEmbeddedCoverBytes(context, Uri.fromFile(downloadedFile), isNcm = false)
        )

        // Verify LyricsManager merges embedded lyrics + translated lyrics for embedded local tracks
        val lyricsManager = LyricsManager(context, ncmApi)
        val lyricResult = lyricsManager.loadLyrics(record.toLocalPlayableMedia(), PlaylistSourceType.LOCAL)
        assertEquals(LyricSource.EMBEDDED, lyricResult.source)
        assertEquals(2, lyricResult.lines.size)
        assertEquals("故事的小黄花", lyricResult.lines[0].text)
        assertEquals("The little yellow flower", lyricResult.lines[0].translation)
    }

    @Test
    fun testManualEmbeddingEnablesExactUidMatchingForUnrelatedFilename() = runBlocking {
        // An unembedded file with an opaque filename ("track_001.flac")
        val flacFile = File(workDir, "track_001.flac").apply {
            writeBytes(buildSyntheticFlacWithVorbis(byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x18, 0x10, 0x20)))
        }
        val uri = Uri.fromFile(flacFile)

        // Before embedding: NcmFileScanner preserves raw filename and leaves artist/album blank
        val beforeScan = NcmFileScanner.scanUri(uri, flacFile.name, context.contentResolver) as PlayableMedia.LocalNcm
        assertEquals("track_001", beforeScan.title)
        assertEquals("", beforeScan.artist)
        assertFalse(beforeScan.hasEmbeddedNcmMetadata)

        val playlistManager = PlaylistManager(context)
        playlistManager.saveOrUpdateSyncedPlaylist(
            ncmPlaylistId = PlaylistManager.LOCAL_FOLDER_PLAYLIST_ID,
            name = "本地扫描文件夹",
            coverImgUrl = null,
            songs = listOf(beforeScan)
        )

        val onlineTrack = PlayableMedia.Online(
            id = sampleMetadata.songId.toString(),
            title = sampleMetadata.title,
            artist = sampleMetadata.artistDisplay,
            album = sampleMetadata.album,
            albumId = sampleMetadata.albumId,
            artistsList = sampleMetadata.artists
        )
        // Before embedding: filename "track_001" cannot match "晴天"
        assertNull(playlistManager.findLocalMatch(onlineTrack))

        // Embed NetEase metadata into the local file via URI
        val embedResult = AudioMetadataEmbedder.embedMetadataIntoUri(
            context = context,
            uri = uri,
            metadata = sampleMetadata,
            coverBytes = sampleCoverPng,
            extensionHint = "flac"
        )
        assertTrue(embedResult.isSuccess)

        // After embedding: NcmFileScanner reads exact NetEase UID, artistsList, albumId
        val afterScan = NcmFileScanner.scanUri(uri, flacFile.name, context.contentResolver) as PlayableMedia.LocalNcm
        assertTrue(afterScan.hasEmbeddedNcmMetadata)
        assertEquals(sampleMetadata.songId.toString(), afterScan.id)
        assertEquals(sampleMetadata.title, afterScan.title)
        assertEquals(sampleMetadata.albumId, afterScan.albumId)
        assertEquals(sampleMetadata.artists, afterScan.artistsList)

        // Updating PlaylistManager immediately enables exact UID matching for cloud tracks
        assertTrue(playlistManager.updateLocalTrackMetadata(uri.toString(), afterScan))
        val matched = playlistManager.findLocalMatch(onlineTrack)
        assertNotNull("Embedded NetEase UID must match regardless of raw filename", matched)
        assertEquals(uri.toString(), matched!!.uri)
        assertEquals(sampleMetadata.albumId, matched.albumId)
        assertEquals(sampleMetadata.artists, matched.artistsList)
    }

    @Test
    fun testEmbedMetadataUi_actionSheetAndSearchDialogEmbedsIntoLocalFile() {
        val flacFile = File(workDir, "03 - Unembedded Song.flac").apply {
            writeBytes(buildSyntheticFlacWithVorbis(byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x18, 0x77, 0x88.toByte())))
        }
        val localMedia = PlayableMedia.LocalNcm(
            id = "local-hash-1",
            title = "03 - Unembedded Song",
            artist = "",
            album = "",
            uri = Uri.fromFile(flacFile).toString(),
            format = AudioFormat.FLAC,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )
        val candidate = PlayableMedia.Online(
            id = "55667788",
            title = "夜曲",
            artist = "周杰伦",
            album = "十一月的萧邦",
            albumId = 887766L,
            artistsList = listOf(NcmArtistBrief(id = 6452L, name = "周杰伦")),
            durationMs = 226000L
        )

        var actionClicked = false

        composeTestRule.setContent {
            SongActionSheetContent(
                media = localMedia,
                isFavorite = false,
                showFavoriteAction = false,
                showEmbedMetadataAction = true,
                hasEmbeddedMetadata = false,
                onDismiss = {},
                onPlayNext = {},
                onToggleFavorite = {},
                onAddToPlaylist = {},
                onEmbedMetadataClick = {
                    actionClicked = true
                }
            )
        }

        // 1. SongActionSheetContent displays "搜索并嵌入网易云元数据"
        composeTestRule.onNodeWithTag("song_action_embed_metadata").assertIsDisplayed()
        composeTestRule.onNodeWithText("搜索并嵌入网易云元数据").assertIsDisplayed()
        composeTestRule.onNodeWithTag("song_action_embed_metadata").performClick()
        assertTrue(actionClicked)
    }

    @Test
    fun testEmbedMetadataDialog_selectsSearchCandidateAndWritesMetadataToDisk() {
        val flacFile = File(workDir, "07_unknown_track.flac").apply {
            writeBytes(buildSyntheticFlacWithVorbis(byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x18, 0x33, 0x44)))
        }
        val localMedia = PlayableMedia.LocalNcm(
            id = "local-hash-2",
            title = "07_unknown_track",
            artist = "",
            album = "",
            uri = Uri.fromFile(flacFile).toString(),
            format = AudioFormat.FLAC,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )
        val candidate = PlayableMedia.Online(
            id = "55667788",
            title = "夜曲",
            artist = "周杰伦",
            album = "十一月的萧邦",
            albumId = 887766L,
            artistsList = listOf(NcmArtistBrief(id = 6452L, name = "周杰伦")),
            durationMs = 226000L
        )
        var embeddedResultMedia: PlayableMedia.LocalNcm? = null

        composeTestRule.setContent {
            EmbedMetadataSheetContent(
                localMedia = localMedia,
                ncmApi = null,
                onDismiss = {},
                onEmbedSuccess = { updated -> embeddedResultMedia = updated },
                searchSongsProvider = { listOf(candidate) },
                embedActionProvider = { ctx, local, picked ->
                    val meta = EmbeddedNcmMetadata(
                        songId = picked.id.toLong(),
                        title = picked.title,
                        artists = picked.artistsList,
                        album = picked.album,
                        albumId = picked.albumId,
                        durationMs = picked.durationMs,
                        lyrics = "[00:00.00]一群嗜血的蚂蚁"
                    )
                    AudioMetadataEmbedder.embedMetadataIntoUri(
                        context = ctx,
                        uri = Uri.parse(local.uri),
                        metadata = meta,
                        coverBytes = sampleCoverPng,
                        extensionHint = "flac"
                    )
                }
            )
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeTestRule.onNodeWithTag("embed_metadata_candidate_55667788").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeTestRule.onNodeWithText("UID: 55667788  ·  专辑UID: 887766").assertIsDisplayed()
        composeTestRule.onNodeWithTag("embed_metadata_candidate_55667788").performClick()

        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            embeddedResultMedia != null
        }

        val updated = embeddedResultMedia!!
        assertTrue(updated.hasEmbeddedNcmMetadata)
        assertEquals("55667788", updated.id)
        assertEquals("夜曲", updated.title)
        assertEquals(887766L, updated.albumId)
        assertEquals(listOf(NcmArtistBrief(id = 6452L, name = "周杰伦")), updated.artistsList)

        val onDisk = AudioMetadataEmbedder.readEmbeddedNcmMetadata(flacFile)
        assertNotNull(onDisk)
        assertEquals(55667788L, onDisk!!.songId)
        assertEquals(887766L, onDisk.albumId)
        assertEquals("[00:00.00]一群嗜血的蚂蚁", onDisk.lyrics)
    }

    @Test
    fun testPostEmbedImmediateMetadata_preservesCoverAndSurvivesDownloadManagerRestart() = runBlocking {
        // 1. MediaStore content://media/... URI must return immediately without walking SAF local_folders
        context.getSharedPreferences("local_folders", Context.MODE_PRIVATE)
            .edit()
            .putStringSet("folders", setOf("content://com.android.externalstorage.documents/tree/primary%3AMusic"))
            .commit()
        val mediaStoreUri = Uri.parse("content://media/external/downloads/23434")
        assertNull(LocalMediaMetadataHelper.findSiblingCover(context, mediaStoreUri, "Once Forgotten"))
        assertNull(LocalMediaMetadataHelper.findSiblingLyrics(context, mediaStoreUri, "Once Forgotten"))

        // 2. sanitizeMediaForSource keeps coverUrl in LOCAL mode when hasEmbeddedNcmMetadata == true,
        //    while still clearing http(s) coverUrl for unembedded local tracks
        val unembedded = PlayableMedia.LocalNcm(
            id = "3314380749",
            title = "Once Forgotten",
            artist = "Raphiel",
            album = "Album",
            coverUrl = "https://p1.music.126.net/test.jpg",
            uri = mediaStoreUri.toString(),
            format = AudioFormat.FLAC,
            isNcm = false,
            hasEmbeddedNcmMetadata = false
        )
        assertNull(
            (Akari.NCM.player.player.AmePlayerEngine.sanitizeMediaForSource(unembedded, PlaylistSourceType.LOCAL)
                as PlayableMedia.LocalNcm).coverUrl
        )
        val embeddedTrack = unembedded.copy(hasEmbeddedNcmMetadata = true)
        assertEquals(
            "https://p1.music.126.net/test.jpg",
            (Akari.NCM.player.player.AmePlayerEngine.sanitizeMediaForSource(embeddedTrack, PlaylistSourceType.LOCAL)
                as PlayableMedia.LocalNcm).coverUrl
        )

        // 3. Updating a downloaded track after manual embedding persists hasEmbeddedNcmMetadata=true across restarts
        val srcFlac = File(workDir, "legacy_dl.flac").apply {
            writeBytes(buildSyntheticFlacWithVorbis(byteArrayOf(0xFF.toByte(), 0xF8.toByte(), 0x69, 0x18, 0x55, 0x66)))
        }
        val downloadsDir = File(workDir, "dl_restart").apply { mkdirs() }
        val sessionManager = UserSessionManager(context)
        val playlistManager = PlaylistManager(context)
        val ncmApi = NcmApi(sessionManager)

        val dlManager1 = AudioDownloadManager(
            context = context,
            ncmApi = ncmApi,
            sessionManager = sessionManager,
            playlistManager = playlistManager,
            downloadsDirOverride = downloadsDir,
            songUrlResolver = { _, q ->
                ResolvedSongUrl(
                    url = Uri.fromFile(srcFlac).toString(),
                    bitrate = 950,
                    sampleRate = 44100,
                    formatType = "flac",
                    level = q.value,
                    size = srcFlac.length(),
                    isFreeTrial = false
                )
            }
        )
        val song = PlayableMedia.Online(
            id = "3314380749",
            title = "Once Forgotten, Nothing Remains (OFNR)",
            artist = "Raphiel",
            album = "Once Forgotten Nothing Remains",
            coverUrl = "https://p1.music.126.net/ofnr.jpg"
        )
        val record = dlManager1.downloadSongBlocking(song, QualityLevel.LOSSLESS).getOrThrow()

        // Simulate a legacy downloaded_tracks.json where hasEmbeddedNcmMetadata was false
        val manualUpdated = record.toLocalPlayableMedia().copy(
            albumId = 349181786L,
            artistsList = listOf(NcmArtistBrief(id = 12345L, name = "Raphiel")),
            hasEmbeddedNcmMetadata = true
        )
        assertTrue(dlManager1.updateDownloadedTrackMetadata(record.uri, manualUpdated))

        // Simulate app restart with fresh PlaylistManager + AudioDownloadManager instances
        val restartedPlaylistManager = PlaylistManager(context)
        val dlManager2 = AudioDownloadManager(
            context = context,
            ncmApi = ncmApi,
            sessionManager = sessionManager,
            playlistManager = restartedPlaylistManager,
            downloadsDirOverride = downloadsDir
        )
        val reloadedRecord = dlManager2.getDownloadedRecord(song.id)
        assertNotNull(reloadedRecord)
        assertTrue("hasEmbeddedNcmMetadata must persist across restarts", reloadedRecord!!.hasEmbeddedNcmMetadata)
        assertEquals(349181786L, reloadedRecord.albumId)

        val downloadedPlaylist = restartedPlaylistManager.playlists.value
            .firstOrNull { it.ncmPlaylistId == PlaylistManager.DOWNLOADED_PLAYLIST_ID }
        assertNotNull(downloadedPlaylist)
        assertTrue(
            "Downloaded playlist item must retain hasEmbeddedNcmMetadata=true after restart",
            downloadedPlaylist!!.songs.first().hasEmbeddedNcmMetadata
        )
    }

    // -------------------------------------------------------------------------
    // Synthetic container builders for deterministic lossless container tests
    // -------------------------------------------------------------------------

    private fun buildSyntheticFlacWithVorbis(
        audioPayload: ByteArray,
        vorbisComments: List<Pair<String, String>> = emptyList()
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))

        // STREAMINFO (34 bytes)
        val hasVorbis = vorbisComments.isNotEmpty()
        out.write(if (hasVorbis) 0x00 else 0x80)
        out.write(0); out.write(0); out.write(34)
        val si = ByteArray(34)
        // 44100 Hz (20 bits), 2 ch (3 bits -> 1), 16-bit (5 bits -> 15)
        val packed = (44100L shl 44) or (1L shl 41) or (15L shl 36) or (44100L * 180L)
        for (i in 0 until 8) {
            si[10 + i] = ((packed ushr (56 - i * 8)) and 0xFF).toByte()
        }
        out.write(si)

        if (hasVorbis) {
            val vc = ByteArrayOutputStream()
            fun writeIntLE(v: Int) {
                vc.write(v and 0xFF); vc.write((v ushr 8) and 0xFF)
                vc.write((v ushr 16) and 0xFF); vc.write((v ushr 24) and 0xFF)
            }
            val vendor = "TestEncoder".toByteArray(Charsets.UTF_8)
            writeIntLE(vendor.size); vc.write(vendor)
            writeIntLE(vorbisComments.size)
            for ((k, v) in vorbisComments) {
                val entry = "$k=$v".toByteArray(Charsets.UTF_8)
                writeIntLE(entry.size); vc.write(entry)
            }
            val vcBytes = vc.toByteArray()
            out.write(0x80 or 4)
            out.write((vcBytes.size ushr 16) and 0xFF)
            out.write((vcBytes.size ushr 8) and 0xFF)
            out.write(vcBytes.size and 0xFF)
            out.write(vcBytes)
        }

        out.write(audioPayload)
        return out.toByteArray()
    }

    private fun buildSyntheticM4a(mdatPayload: ByteArray): Pair<ByteArray, Int> {
        fun atom(type: String, body: ByteArray): ByteArray {
            val total = 8 + body.size
            val bb = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN)
            bb.putInt(total)
            bb.put(type.toByteArray(Charsets.ISO_8859_1))
            bb.put(body)
            return bb.array()
        }

        val ftyp = atom("ftyp", "M4A ".toByteArray(Charsets.ISO_8859_1) + ByteArray(4) + "M4A isom".toByteArray(Charsets.ISO_8859_1))

        // Build moov with nested trak -> mdia -> minf -> stbl -> stco (placeholder offset)
        fun buildMoov(chunkOffset: Int): ByteArray {
            val stcoBody = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN).apply {
                putInt(0) // version + flags
                putInt(1) // entry_count
                putInt(chunkOffset)
            }.array()
            val stco = atom("stco", stcoBody)
            val stbl = atom("stbl", stco)
            val minf = atom("minf", stbl)
            val mdia = atom("mdia", minf)
            val trak = atom("trak", mdia)
            return atom("moov", trak)
        }

        val dummyMoov = buildMoov(0)
        val realChunkOffset = ftyp.size + dummyMoov.size + 8 // 8 bytes of mdat header
        val realMoov = buildMoov(realChunkOffset)
        val mdat = atom("mdat", mdatPayload)

        val full = ByteArrayOutputStream().apply {
            write(ftyp)
            write(realMoov)
            write(mdat)
        }.toByteArray()
        return full to realChunkOffset
    }

    private fun findFirstStcoOffset(mp4Bytes: ByteArray): Int {
        val needle = "stco".toByteArray(Charsets.ISO_8859_1)
        for (i in 4 until mp4Bytes.size - 16) {
            if (mp4Bytes[i] == needle[0] &&
                mp4Bytes[i + 1] == needle[1] &&
                mp4Bytes[i + 2] == needle[2] &&
                mp4Bytes[i + 3] == needle[3]
            ) {
                // i+4..i+7: version+flags, i+8..i+11: count, i+12..i+15: first entry
                return ByteBuffer.wrap(mp4Bytes, i + 12, 4).order(ByteOrder.BIG_ENDIAN).int
            }
        }
        return -1
    }
}
