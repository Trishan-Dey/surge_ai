package com.example.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CreativePromptTest {

    @Test
    fun `video prompt extracts description`() {
        assertEquals(
            "a futuristic city",
            matchVideoGenerationPrompt("Generate a video of a futuristic city")
        )
    }

    @Test
    fun `video prompt matches turn into video`() {
        val r = matchVideoGenerationPrompt("Turn that into a short video")
        // "that" alone is too vague — must not misfire into generation.
        assertNull(r)
    }

    @Test
    fun `image url builder clamps size`() {
        val url = ImageGenerationClient.buildUrl("a cat", 99999, -5, 42, null)
        assert(url.contains("width=2048"))
        assert(url.contains("height=256"))
        assert(url.contains("nologo=true"))
    }

    @Test
    fun `snap duration to Agnes accepted values`() {
        assertEquals(5, VideoGenerationClient.snapDuration(5))
        assertEquals(5, VideoGenerationClient.snapDuration(7))
        assertEquals(10, VideoGenerationClient.snapDuration(9))
        assertEquals(10, VideoGenerationClient.snapDuration(12))
        assertEquals(15, VideoGenerationClient.snapDuration(16))
        assertEquals(20, VideoGenerationClient.snapDuration(99))
    }

    @Test
    fun `parse real Agnes submit response`() {
        assertEquals(
            "abc123def456",
            VideoGenerationClient.parseSubmitResponse(
                """{"ok":true,"task_id":"abc123def456","dir_name":"20260101_120000_abc123def456"}"""
            )
        )
        assertNull(VideoGenerationClient.parseSubmitResponse("""{"ok":false}"""))
        assertNull(VideoGenerationClient.parseSubmitResponse("not json"))
    }

    @Test
    fun `parse real Agnes task state`() {
        val running = VideoGenerationClient.parseTaskState(
            """{"task_id":"abc","status":"running","current_step":"video_gen","current_status":"running","current_progress":0.42,"current_message":"generating"}"""
        )!!
        assertEquals("running", running.first)
        assertEquals(0.42f, running.second, 0.001f)
        assertEquals("generating", running.third)

        val done = VideoGenerationClient.parseTaskState(
            """{"task_id":"abc","status":"completed","current_progress":1.0,"current_message":"done"}"""
        )!!
        assertEquals("completed", done.first)

        assertNull(VideoGenerationClient.parseTaskState("garbage"))
    }

    @Test
    fun `friendly error maps missing server key`() {
        assertEquals(
            "The video server has no Agnes API key yet. Open its Web UI, add your key, then try again.",
            VideoGenerationClient.friendlyError("Couldn't start video generation (HTTP 400: API key missing)")
        )
        assertEquals(
            "The video server rejected that request. Try a shorter prompt.",
            VideoGenerationClient.friendlyError("Couldn't start video generation (HTTP 422: bad duration)")
        )
        assertEquals(
            "Custom message",
            VideoGenerationClient.friendlyError("Custom message")
        )
    }

    @Test
    fun `direct frame presets match upstream`() {
        assertEquals(Pair(121, 24), DirectAgnesClient.frameConfig(5))
        assertEquals(Pair(241, 24), DirectAgnesClient.frameConfig(10))
        assertEquals(Pair(361, 24), DirectAgnesClient.frameConfig(15))
        assertEquals(Pair(409, 24), DirectAgnesClient.frameConfig(18))
        assertEquals(Pair(409, 22), DirectAgnesClient.frameConfig(20))
        assertEquals(Pair(121, 24), DirectAgnesClient.frameConfig(7))
    }

    @Test
    fun `direct submit payload shape`() {
        val payload = DirectAgnesClient.submitPayload(
            model = "agnes-video-v2.0", prompt = "a cat", width = 1280, height = 720,
            numFrames = 121, frameRate = 24
        )
        assert(payload.contains("\"model\":\"agnes-video-v2.0\""))
        assert(payload.contains("\"num_frames\":121"))
        assert(payload.contains("\"frame_rate\":24"))
        assertEquals("vid-1", DirectAgnesClient.parseSubmitId("""{"video_id":"vid-1"}"""))
        assertNull(DirectAgnesClient.parseSubmitId("""{"error":"nope"}"""))
    }

    @Test
    fun `direct poll parsing normalizes progress`() {
        val running = DirectAgnesClient.parsePollState(
            """{"status":"running","progress":42,"video_url":null}"""
        )!!
        assertEquals("running", running.status)
        assertEquals(0.42f, running.progress, 0.001f)
        assertNull(running.videoUrl)

        val done = DirectAgnesClient.parsePollState(
            """{"status":"COMPLETED","progress":100,"video_url":"https://cdn.example/v.mp4"}"""
        )!!
        assertEquals("completed", done.status)
        assertEquals(1f, done.progress, 0.001f)
        assertEquals("https://cdn.example/v.mp4", done.videoUrl)

        val failed = DirectAgnesClient.parsePollState(
            """{"status":"failed","error":{"code":"invalid_token","message":"bad key"}}"""
        )!!
        assertEquals("failed", failed.status)
        assertEquals("bad key", failed.message)

        assertNull(DirectAgnesClient.parsePollState("garbage"))
    }

    @Test
    fun `direct friendly error maps bad key`() {
        assertEquals(
            "That Agnes key didn't work. Check it on platform.agnes-ai.com and try again.",
            DirectAgnesClient.friendlyDirectError("HTTP 401: invalid key")
        )
        assertEquals(
            "Agnes is rate-limiting right now. Wait a minute and try again.",
            DirectAgnesClient.friendlyDirectError("HTTP 429: rate limited")
        )
        assertEquals(
            "Couldn't start video generation.",
            DirectAgnesClient.friendlyDirectError(null)
        )
    }

    @Test
    fun `direct poll pacing stays bounded`() {
        assertEquals(20_000L, DirectAgnesClient.nextInterval(0))
        assertEquals(25_000L, DirectAgnesClient.nextInterval(5))
        assertEquals(60_000L, DirectAgnesClient.nextInterval(100))
    }

    @Test
    fun `pollinations video url shape`() {
        val url = PollinationsVideoClient.buildUrl("a waterfall", "veo", 5, 42)!!
        assert(url.startsWith("https://gen.pollinations.ai/video/"))
        assert(url.contains("model=veo"))
        assert(url.contains("duration=4") || url.contains("duration=6"))
        assert(url.contains("private=true"))
        assert(!url.contains("key="))
    }

    @Test
    fun `pollinations duration snap`() {
        assertEquals(4, PollinationsVideoClient.snapDuration(5))
        assertEquals(6, PollinationsVideoClient.snapDuration(7))
        assertEquals(8, PollinationsVideoClient.snapDuration(99))
    }

    @Test
    fun `pollinations friendly errors`() {
        assertEquals(
            "That Pollinations key didn't work. Check it on enter.pollinations.ai and try again.",
            PollinationsVideoClient.friendlyPollinationsError("HTTP 401")
        )
        assertEquals(
            "Out of Pollen for video. Top up at enter.pollinations.ai and try again.",
            PollinationsVideoClient.friendlyPollinationsError("HTTP 402")
        )
        assertEquals(
            "Couldn't create that video. Please try again.",
            PollinationsVideoClient.friendlyPollinationsError(null)
        )
    }

    @Test
    fun `pollinations mp4 sniffing`() {
        val good = createTempFile(suffix = ".mp4")
        good.writeBytes(byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 0, 0, 0, 0))
        assert(PollinationsVideoClient.looksLikeMp4(good))
        val bad = createTempFile(suffix = ".mp4")
        bad.writeText("<html>nope</html>")
        assert(!PollinationsVideoClient.looksLikeMp4(bad))
        good.delete()
        bad.delete()
    }
}
