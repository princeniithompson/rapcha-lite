package com.princeniithompson.rapcha.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipInputStream

data class WhatsAppMessage(
    val timestampRaw: String,
    val sender: String,
    val text: String
)

data class MediaUsageCounts(
    val stickers: Int = 0,
    val photos: Int = 0,
    val voiceNotes: Int = 0,
    val videos: Int = 0,
    val contacts: Int = 0,
    val documents: Int = 0,
    val genericOmitted: Int = 0
) {
    val typedTotal: Int
        get() = stickers + photos + voiceNotes + videos + contacts + documents

    val total: Int
        get() = typedTotal + genericOmitted

    operator fun plus(other: MediaUsageCounts): MediaUsageCounts = MediaUsageCounts(
        stickers = stickers + other.stickers,
        photos = photos + other.photos,
        voiceNotes = voiceNotes + other.voiceNotes,
        videos = videos + other.videos,
        contacts = contacts + other.contacts,
        documents = documents + other.documents,
        genericOmitted = genericOmitted + other.genericOmitted
    )

    fun toStyleSignalLine(): String {
        if (total <= 0) return ""
        if (typedTotal <= 0) {
            return if (genericOmitted >= 10) "Frequently shares media in chat." else ""
        }
        val ranked = listOf(
            "stickers" to stickers,
            "voice notes" to voiceNotes,
            "photos" to photos,
            "videos" to videos,
            "contacts" to contacts,
            "documents" to documents
        ).filter { it.second > 0 }.sortedByDescending { it.second }

        if (ranked.isEmpty()) return ""
        val top = ranked.take(2).map { it.first }
        val rest = ranked.drop(2).take(2).map { it.first }

        val topPhrase = when (top.size) {
            1 -> top[0]
            else -> "${top[0]} and ${top[1]}"
        }
        val lead = if (typedTotal >= 15) "Often sends $topPhrase" else "Sometimes shares $topPhrase"
        return if (rest.isNotEmpty()) {
            "$lead (also shares ${rest.joinToString(" and ")})."
        } else {
            "$lead."
        }
    }
}

enum class WhatsAppDateOrder {
    MONTH_FIRST,
    DAY_FIRST,
    UNKNOWN
}

data class ImportedChatFile(
    val fileName: String,
    val messageCount: Int,
    val messages: List<WhatsAppMessage>,
    val mediaCounts: MediaUsageCounts = MediaUsageCounts(),
    val dateOrder: WhatsAppDateOrder = WhatsAppDateOrder.UNKNOWN
)

data class ParsedWhatsAppBundle(
    val files: List<ImportedChatFile>,
    val allMessages: List<WhatsAppMessage>,
    val speakersRanked: List<Pair<String, Int>>,
    val suggestedUserSpeaker: String,
    val suggestedPartnerSpeaker: String,
    val mediaCounts: MediaUsageCounts = MediaUsageCounts(),
    val mediaStyleSignal: String = "",
    val dateOrder: WhatsAppDateOrder = WhatsAppDateOrder.UNKNOWN
)

internal data class ParsedRawChatResult(
    val messages: List<WhatsAppMessage>,
    val mediaCounts: MediaUsageCounts,
    val dateOrder: WhatsAppDateOrder
)

/**
 * Zero-permission WhatsApp export parser supporting both "Export with media" (`.zip`)
 * and "Export without media" (`.txt` or `.zip`) across Android and iOS timestamp formats.
 *
 * - Reads ONLY the `.txt` inside `.zip` archives in memory (never extracts or uploads media files).
 * - Joins multi-line messages into a single message.
 * - Excludes system notices, `<Media omitted>`, and `<file name> (file attached)` lines from message counts
 *   and from Gemini transcript messages, while summarizing media habits into a compact style signal.
 */
object WhatsAppChatParser {
    const val MAX_IMPORT_FILES = 2
    private const val MAX_TXT_CHARS = 12 * 1024 * 1024 // 12M chars (~24MB text) guard
    private const val DEFAULT_SAMPLE_CHAR_BUDGET = 26_000

    // Android format: "10/3/25, 10:43 PM - Sender: message" or "12/05/2026, 21:14 - Sender: message"
    private val ANDROID_LINE_REGEX = Regex(
        """^(\d{1,4}[./-]\d{1,2}[./-]\d{2,4},?\s+\d{1,2}:\d{2}(?::\d{2})?(?:\s*[aApP]\.?[mM]\.?)?)\s*[-–]\s*([^:]{1,64}):\s*(.*)$"""
    )

    // iOS format: "[10/3/25, 10:43:05 PM] Sender: message"
    private val IOS_LINE_REGEX = Regex(
        """^\[(\d{1,4}[./-]\d{1,2}[./-]\d{2,4},?\s+\d{1,2}:\d{2}(?::\d{2})?(?:\s*[aApP]\.?[mM]\.?)?)]\s*([^:]{1,64}):\s*(.*)$"""
    )

    // Timestamped system event line (no sender colon after separator)
    private val TIMESTAMP_PREFIX_REGEX = Regex(
        """^\[?(\d{1,4})[./-](\d{1,2})[./-](\d{2,4}),?\s+\d{1,2}:\d{2}(?::\d{2})?(?:\s*[aApP]\.?[mM]\.?)?]?.*$"""
    )

    // "<file name> (file attached)" or iOS "<attached: 00000012-STICKER.webp>"
    private val FILE_ATTACHED_REGEX = Regex(
        """^(.+?)\s*\(file attached\)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val IOS_ATTACHED_REGEX = Regex(
        """^<attached:\s*(.+?)>\s*$""",
        RegexOption.IGNORE_CASE
    )

    private val MEDIA_OMITTED_EXACT = setOf(
        "<media omitted>",
        "media omitted",
        "image omitted",
        "video omitted",
        "audio omitted",
        "sticker omitted",
        "gif omitted",
        "document omitted",
        "contact card omitted"
    )

    private val NON_TEXT_PLACEHOLDERS = setOf(
        "this message was deleted",
        "you deleted this message",
        "null",
        "missed voice call",
        "missed video call",
        "missed group voice call",
        "missed group video call",
        "waiting for this message"
    )

    fun parseUri(context: Context, uri: Uri): Result<ImportedChatFile> {
        return try {
            val fileName = queryDisplayName(context, uri) ?: "whatsapp_chat.txt"
            val stream = context.contentResolver.openInputStream(uri)
                ?: return Result.failure(IllegalStateException("Could not open $fileName"))

            stream.use { input ->
                val isZip = isZipFile(fileName, uri)
                val extractedZip = if (isZip) extractTxtAndMediaStatsFromZip(input) else null
                if (isZip && (extractedZip == null || extractedZip.chatText.isBlank())) {
                    return Result.failure(
                        IllegalArgumentException("No chat .txt file found inside this zip archive.")
                    )
                }
                val rawText = extractedZip?.chatText ?: readBoundedUtf8(input)
                if (rawText.isBlank()) {
                    return Result.failure(IllegalArgumentException("No readable chat text found in $fileName."))
                }

                val parsed = parseRawChatWithStats(rawText)
                if (parsed.messages.isEmpty()) {
                    return Result.failure(
                        IllegalArgumentException("Could not find text messages in $fileName.")
                    )
                }

                // Prefer typed media counts parsed from the chat text; if the text only had
                // "<Media omitted>" or fewer typed lines than the zip entries, take the higher per-type count.
                val zipMedia = extractedZip?.zipMediaCounts ?: MediaUsageCounts()
                val mergedMedia = MediaUsageCounts(
                    stickers = maxOf(parsed.mediaCounts.stickers, zipMedia.stickers),
                    photos = maxOf(parsed.mediaCounts.photos, zipMedia.photos),
                    voiceNotes = maxOf(parsed.mediaCounts.voiceNotes, zipMedia.voiceNotes),
                    videos = maxOf(parsed.mediaCounts.videos, zipMedia.videos),
                    contacts = maxOf(parsed.mediaCounts.contacts, zipMedia.contacts),
                    documents = maxOf(parsed.mediaCounts.documents, zipMedia.documents),
                    genericOmitted = parsed.mediaCounts.genericOmitted
                )

                Result.success(
                    ImportedChatFile(
                        fileName = fileName,
                        messageCount = parsed.messages.size,
                        messages = parsed.messages,
                        mediaCounts = mergedMedia,
                        dateOrder = parsed.dateOrder
                    )
                )
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun combineImportedFiles(
        files: List<ImportedChatFile>,
        profileDisplayName: String = "",
        profileEmail: String = ""
    ): ParsedWhatsAppBundle {
        val cappedFiles = files.take(MAX_IMPORT_FILES)
        val combined = cappedFiles.flatMap { it.messages }
        val totalMedia = cappedFiles.fold(MediaUsageCounts()) { acc, file -> acc + file.mediaCounts }
        val inferredOrder = cappedFiles.firstOrNull { it.dateOrder != WhatsAppDateOrder.UNKNOWN }?.dateOrder
            ?: WhatsAppDateOrder.UNKNOWN

        val counts = LinkedHashMap<String, Int>()
        combined.forEach { msg ->
            counts[msg.sender] = (counts[msg.sender] ?: 0) + 1
        }
        val ranked = counts.entries
            .sortedByDescending { it.value }
            .map { it.key to it.value }

        val speakers = ranked.map { it.first }
        val suggestedUser = detectUserSpeaker(
            speakers = speakers,
            profileDisplayName = profileDisplayName,
            profileEmail = profileEmail
        )
        val suggestedPartner = speakers.firstOrNull { !it.equals(suggestedUser, ignoreCase = true) }
            ?: speakers.firstOrNull().orEmpty()

        return ParsedWhatsAppBundle(
            files = cappedFiles,
            allMessages = combined,
            speakersRanked = ranked,
            suggestedUserSpeaker = suggestedUser,
            suggestedPartnerSpeaker = suggestedPartner,
            mediaCounts = totalMedia,
            mediaStyleSignal = totalMedia.toStyleSignalLine(),
            dateOrder = inferredOrder
        )
    }

    /**
     * Parses raw WhatsApp exported text (Android & iOS formats), joins multi-line messages into
     * one message, strips media-only lines (`<Media omitted>` and `<file name> (file attached)`),
     * and returns only real text messages.
     */
    fun parseRawChatText(rawText: String): List<WhatsAppMessage> =
        parseRawChatWithStats(rawText).messages

    internal fun parseRawChatWithStats(rawText: String): ParsedRawChatResult {
        val result = ArrayList<WhatsAppMessage>(256)
        var stickers = 0
        var photos = 0
        var voiceNotes = 0
        var videos = 0
        var contacts = 0
        var documents = 0
        var genericOmitted = 0

        var firstOver12Count = 0
        var secondOver12Count = 0

        var currentTimestamp = ""
        var currentSender = ""
        val currentLines = ArrayList<String>(4)

        fun recordMediaFromFilename(fileName: String) {
            when (classifyMediaFileName(fileName)) {
                MediaKind.STICKER -> stickers++
                MediaKind.PHOTO -> photos++
                MediaKind.VOICE_NOTE -> voiceNotes++
                MediaKind.VIDEO -> videos++
                MediaKind.CONTACT -> contacts++
                MediaKind.DOCUMENT -> documents++
                MediaKind.OTHER -> genericOmitted++
            }
        }

        fun recordOmittedVariant(lowerLine: String) {
            when {
                lowerLine.contains("sticker") || lowerLine.contains("gif") -> stickers++
                lowerLine.contains("image") || lowerLine.contains("photo") -> photos++
                lowerLine.contains("audio") || lowerLine.contains("voice") -> voiceNotes++
                lowerLine.contains("video") -> videos++
                lowerLine.contains("contact") -> contacts++
                lowerLine.contains("document") -> documents++
                else -> genericOmitted++
            }
        }

        fun flushCurrent() {
            if (currentSender.isEmpty()) return
            val keptTextLines = ArrayList<String>(currentLines.size)
            for (rawSegment in currentLines) {
                val seg = sanitizeMessageText(rawSegment)
                if (seg.isEmpty()) continue
                val attachedFile = extractAttachedFileName(seg)
                if (attachedFile != null) {
                    recordMediaFromFilename(attachedFile)
                    continue
                }
                val lowerSeg = seg.lowercase(Locale.US)
                if (lowerSeg in MEDIA_OMITTED_EXACT) {
                    recordOmittedVariant(lowerSeg)
                    continue
                }
                if (isNonTextPlaceholder(lowerSeg)) {
                    continue
                }
                keptTextLines.add(seg)
            }

            if (keptTextLines.isNotEmpty()) {
                result.add(
                    WhatsAppMessage(
                        timestampRaw = currentTimestamp,
                        sender = currentSender,
                        text = keptTextLines.joinToString("\n")
                    )
                )
            }
            currentTimestamp = ""
            currentSender = ""
            currentLines.clear()
        }

        rawText.lineSequence().forEachIndexed { lineIndex, rawLine ->
            val line = stripDirectionalMarks(rawLine).trimEnd('\r')
            val androidMatch = ANDROID_LINE_REGEX.matchEntire(line)
            val iosMatch = if (androidMatch == null) IOS_LINE_REGEX.matchEntire(line) else null
            val match = androidMatch ?: iosMatch

            if (match != null) {
                flushCurrent()
                val ts = match.groupValues[1].trim()
                val sender = stripDirectionalMarks(match.groupValues[2]).trim()
                val body = match.groupValues[3]
                observeDateParts(ts) { first, second ->
                    if (first in 13..31 && second in 1..12) firstOver12Count++
                    else if (second in 13..31 && first in 1..12) secondOver12Count++
                }
                if (sender.isNotEmpty() && !isSystemSender(sender)) {
                    currentTimestamp = ts
                    currentSender = sender
                    currentLines.add(body)
                }
            } else {
                val tsPrefix = TIMESTAMP_PREFIX_REGEX.matchEntire(line)
                if (tsPrefix != null) {
                    // Any new timestamped line without "Sender: " is a WhatsApp system notice
                    // (first-line encryption banner, group notice, call notice, etc.)
                    flushCurrent()
                    val first = tsPrefix.groupValues[1].toIntOrNull() ?: 0
                    val second = tsPrefix.groupValues[2].toIntOrNull() ?: 0
                    if (first in 13..31 && second in 1..12) firstOver12Count++
                    else if (second in 13..31 && first in 1..12) secondOver12Count++
                } else if (lineIndex == 0 && isLikelySystemBanner(line)) {
                    flushCurrent()
                } else if (currentSender.isNotEmpty() && line.isNotBlank()) {
                    // Multi-line continuation of the current message
                    currentLines.add(line.trim())
                }
            }
        }
        flushCurrent()

        val inferredOrder = when {
            secondOver12Count > firstOver12Count -> WhatsAppDateOrder.MONTH_FIRST
            firstOver12Count > secondOver12Count -> WhatsAppDateOrder.DAY_FIRST
            else -> WhatsAppDateOrder.UNKNOWN
        }

        return ParsedRawChatResult(
            messages = result,
            mediaCounts = MediaUsageCounts(
                stickers = stickers,
                photos = photos,
                voiceNotes = voiceNotes,
                videos = videos,
                contacts = contacts,
                documents = documents,
                genericOmitted = genericOmitted
            ),
            dateOrder = inferredOrder
        )
    }

    /**
     * Measures how often the user sends Unicode emojis in this chat (percentage of messages containing
     * an emoji) so Gemini can freely choose an Emoji badge for expressive chats or a colored Vector Icon
     * badge for formal/low-emoji chats.
     */
    fun computeEmojiUsageSummary(messages: List<WhatsAppMessage>, userSpeaker: String): String {
        if (messages.isEmpty()) return ""
        val userMsgs = messages.filter { it.sender.equals(userSpeaker, ignoreCase = true) }
        val pool = if (userMsgs.isNotEmpty()) userMsgs else messages
        val withEmoji = pool.count { containsEmoji(it.text) }
        val percent = ((withEmoji * 100f) / pool.size.toFloat()).toInt()
        return when {
            percent >= 25 -> "High emoji usage (~$percent% of messages contain emojis)."
            percent >= 8 -> "Moderate emoji usage (~$percent% of messages contain emojis)."
            else -> "Low/minimal emoji usage (~$percent% of messages contain emojis)."
        }
    }

    /**
     * Auto-detects which speaker in the WhatsApp export is the Rapcha user by comparing
     * against the signed-in profile display name or email prefix.
     */
    fun detectUserSpeaker(
        speakers: List<String>,
        profileDisplayName: String,
        profileEmail: String = ""
    ): String {
        if (speakers.isEmpty()) return ""
        if (speakers.size == 1) return speakers.first()

        val cleanProfile = profileDisplayName.trim().lowercase(Locale.US)
        val profileTokens = cleanProfile.split(Regex("""[\s._-]+""")).filter { it.length >= 2 }
        val emailLocal = profileEmail.substringBefore("@").trim().lowercase(Locale.US)

        if (cleanProfile.isNotEmpty()) {
            speakers.firstOrNull { it.trim().lowercase(Locale.US) == cleanProfile }?.let { return it }
            speakers.firstOrNull { sp ->
                val s = sp.trim().lowercase(Locale.US)
                s.length >= 2 && (cleanProfile.contains(s) || s.contains(cleanProfile))
            }?.let { return it }
            if (profileTokens.isNotEmpty()) {
                val bestTokenMatch = speakers.maxByOrNull { sp ->
                    val spTokens = sp.trim().lowercase(Locale.US).split(Regex("""[\s._-]+"""))
                    spTokens.count { t -> t.length >= 2 && t in profileTokens }
                }
                val bestScore = bestTokenMatch?.let { sp ->
                    val spTokens = sp.trim().lowercase(Locale.US).split(Regex("""[\s._-]+"""))
                    spTokens.count { t -> t.length >= 2 && t in profileTokens }
                } ?: 0
                if (bestScore > 0 && bestTokenMatch != null) return bestTokenMatch
            }
        }

        if (emailLocal.length >= 3) {
            speakers.firstOrNull { sp ->
                val compactSpeaker = sp.lowercase(Locale.US).replace(Regex("""[^a-z0-9]"""), "")
                compactSpeaker.length >= 3 && emailLocal.contains(compactSpeaker)
            }?.let { return it }
        }

        speakers.firstOrNull { it.equals("You", ignoreCase = true) }?.let { return it }
        return speakers.first()
    }

    /**
     * Builds a rich, token-safe transcript sample combining the most recent conversation arc
     * (~56% of budget) and evenly distributed earlier exchanges (~44% of budget) so Gemini
     * learns the user's real voice, slang, teasing, yes/no habits, and current context without
     * ever approaching Free Tier TPM ceilings.
     */
    fun buildAnalysisSample(
        messages: List<WhatsAppMessage>,
        userSpeaker: String,
        partnerSpeaker: String,
        maxChars: Int = DEFAULT_SAMPLE_CHAR_BUDGET
    ): String {
        if (messages.isEmpty()) return ""

        val formatted = messages.map { msg ->
            val roleTag = when {
                msg.sender.equals(userSpeaker, ignoreCase = true) -> "$userSpeaker (ME)"
                partnerSpeaker.isNotBlank() && msg.sender.equals(partnerSpeaker, ignoreCase = true) -> "$partnerSpeaker (THEM)"
                else -> msg.sender
            }
            val compactText = msg.text.replace('\n', ' ').trim().take(360)
            "$roleTag: $compactText"
        }

        val fullJoined = formatted.joinToString("\n")
        if (fullJoined.length <= maxChars) {
            return fullJoined
        }

        val recentBudget = (maxChars * 0.56f).toInt()
        val earlierBudget = (maxChars - recentBudget - 120).coerceAtLeast(2_000)

        val recentLines = ArrayList<String>()
        var recentChars = 0
        var recentStartIndex = formatted.size
        for (i in formatted.lastIndex downTo 0) {
            val line = formatted[i]
            if (recentChars + line.length + 1 > recentBudget && recentLines.isNotEmpty()) break
            recentLines.add(line)
            recentChars += line.length + 1
            recentStartIndex = i
        }
        recentLines.reverse()

        val earlierLines = ArrayList<String>()
        if (recentStartIndex > 0) {
            val windowSize = 3
            val maxWindows = (earlierBudget / 240).coerceIn(6, 40)
            val stride = (recentStartIndex / maxWindows).coerceAtLeast(windowSize)
            var earlierChars = 0
            var idx = 0
            while (idx < recentStartIndex && earlierChars < earlierBudget) {
                val end = (idx + windowSize).coerceAtMost(recentStartIndex)
                for (j in idx until end) {
                    val line = formatted[j]
                    if (earlierChars + line.length + 1 > earlierBudget) break
                    earlierLines.add(line)
                    earlierChars += line.length + 1
                }
                if (earlierChars + 4 < earlierBudget) {
                    earlierLines.add("---")
                    earlierChars += 4
                }
                idx += stride
            }
        }

        return buildString {
            if (earlierLines.isNotEmpty()) {
                append("=== EARLIER CONVERSATION SAMPLES ===\n")
                earlierLines.forEach { append(it).append('\n') }
                append("\n")
            }
            append("=== MOST RECENT CONVERSATION ===\n")
            recentLines.forEach { append(it).append('\n') }
        }.trim()
    }

    internal data class ZipInspectionResult(
        val chatText: String,
        val zipMediaCounts: MediaUsageCounts
    )

    internal fun extractChatTextFromZipBytes(zipBytes: ByteArray): String {
        return extractTxtAndMediaStatsFromZip(ByteArrayInputStream(zipBytes)).chatText
    }

    internal fun inspectZipBytes(zipBytes: ByteArray): ZipInspectionResult {
        return extractTxtAndMediaStatsFromZip(ByteArrayInputStream(zipBytes))
    }

    /**
     * Streams a `.zip` archive in memory: reads ONLY `.txt` chat entries and NEVER reads or
     * extracts media files—only inspects entry file names to tally media type counts.
     */
    private fun extractTxtAndMediaStatsFromZip(input: InputStream): ZipInspectionResult {
        var bestText = ""
        var stickers = 0
        var photos = 0
        var voiceNotes = 0
        var videos = 0
        var contacts = 0
        var documents = 0

        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val entryName = entry.name
                val baseName = entryName.substringAfterLast('/')
                if (!entry.isDirectory && !baseName.startsWith(".") && !entryName.startsWith("__MACOSX/")) {
                    if (baseName.lowercase(Locale.US).endsWith(".txt")) {
                        val content = readBoundedUtf8(zis)
                        if (content.length > bestText.length) {
                            bestText = content
                        }
                    } else {
                        // Do NOT read bytes of media entries — classify strictly by name/extension!
                        when (classifyMediaFileName(baseName)) {
                            MediaKind.STICKER -> stickers++
                            MediaKind.PHOTO -> photos++
                            MediaKind.VOICE_NOTE -> voiceNotes++
                            MediaKind.VIDEO -> videos++
                            MediaKind.CONTACT -> contacts++
                            MediaKind.DOCUMENT -> documents++
                            MediaKind.OTHER -> Unit
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return ZipInspectionResult(
            chatText = bestText,
            zipMediaCounts = MediaUsageCounts(
                stickers = stickers,
                photos = photos,
                voiceNotes = voiceNotes,
                videos = videos,
                contacts = contacts,
                documents = documents
            )
        )
    }

    private enum class MediaKind {
        STICKER, PHOTO, VOICE_NOTE, VIDEO, CONTACT, DOCUMENT, OTHER
    }

    private fun classifyMediaFileName(rawName: String): MediaKind {
        val name = rawName.trim().substringAfterLast('/').lowercase(Locale.US)
        val ext = name.substringAfterLast('.', "")
        return when {
            ext == "webp" || ext == "was" || ext == "gif" || name.startsWith("stk-") || name.contains("sticker") -> MediaKind.STICKER
            ext == "opus" || ext == "ogg" || ext == "m4a" || ext == "mp3" || ext == "aac" || ext == "wav" ||
                name.startsWith("ptt-") || name.startsWith("aud-") || name.contains("audio") -> MediaKind.VOICE_NOTE
            ext == "jpg" || ext == "jpeg" || ext == "png" || ext == "heic" || ext == "bmp" ||
                name.startsWith("img-") || name.contains("photo") -> MediaKind.PHOTO
            ext == "mp4" || ext == "mov" || ext == "3gp" || ext == "mkv" || ext == "webm" ||
                name.startsWith("vid-") || name.contains("video") -> MediaKind.VIDEO
            ext == "vcf" || name.contains("contact") -> MediaKind.CONTACT
            ext == "pdf" || ext == "doc" || ext == "docx" || ext == "xls" || ext == "xlsx" || ext == "ppt" || ext == "pptx" -> MediaKind.DOCUMENT
            else -> MediaKind.OTHER
        }
    }

    private fun extractAttachedFileName(segment: String): String? {
        FILE_ATTACHED_REGEX.matchEntire(segment)?.let { return it.groupValues[1].trim() }
        IOS_ATTACHED_REGEX.matchEntire(segment)?.let { return it.groupValues[1].trim() }
        return null
    }

    private fun observeDateParts(ts: String, onParts: (Int, Int) -> Unit) {
        val parts = ts.substringBefore(',').substringBefore(' ').split('/', '.', '-')
        if (parts.size >= 3) {
            val first = parts[0].toIntOrNull() ?: return
            val second = parts[1].toIntOrNull() ?: return
            // Skip YYYY-MM-DD (year first)
            if (first > 31) return
            onParts(first, second)
        }
    }

    private fun containsEmoji(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val isEmoji = (cp in 0x1F300..0x1FAFF) ||
                (cp in 0x2600..0x27BF) ||
                (cp in 0x1F1E6..0x1F1FF)
            if (isEmoji) return true
            i += Character.charCount(cp)
        }
        return false
    }

    private fun readBoundedUtf8(input: InputStream): String {
        val sb = StringBuilder()
        val reader = BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8))
        val buffer = CharArray(8192)
        var total = 0
        while (total < MAX_TXT_CHARS) {
            val read = reader.read(buffer, 0, buffer.size)
            if (read <= 0) break
            val allowed = (MAX_TXT_CHARS - total).coerceAtMost(read)
            sb.append(buffer, 0, allowed)
            total += allowed
        }
        return sb.toString()
    }

    private fun isZipFile(fileName: String, uri: Uri): Boolean {
        val lowerName = fileName.lowercase(Locale.US)
        val lowerUri = uri.toString().lowercase(Locale.US)
        return lowerName.endsWith(".zip") || lowerUri.endsWith(".zip")
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            } ?: uri.lastPathSegment?.substringAfterLast('/')
        } catch (_: Throwable) {
            uri.lastPathSegment?.substringAfterLast('/')
        }
    }

    private fun stripDirectionalMarks(raw: String): String {
        return raw
            .replace("\uFEFF", "")
            .replace("\u200E", "")
            .replace("\u200F", "")
            .replace("\u202A", "")
            .replace("\u202B", "")
            .replace("\u202C", "")
            .replace("\u202D", "")
            .replace("\u202E", "")
            .replace("\u202F", " ")
            .replace("\u00A0", " ")
    }

    private fun sanitizeMessageText(raw: String): String {
        return stripDirectionalMarks(raw)
            .replace("<This message was edited>", "")
            .trim()
    }

    private fun isNonTextPlaceholder(lower: String): Boolean {
        if (lower.isEmpty()) return true
        return lower in NON_TEXT_PLACEHOLDERS || lower.contains("end-to-end encrypted")
    }

    private fun isSystemSender(sender: String): Boolean {
        val lower = sender.lowercase(Locale.US)
        return lower.contains("end-to-end encrypted") ||
            lower.startsWith("messages and calls") ||
            lower.startsWith("you created group")
    }

    private fun isLikelySystemBanner(line: String): Boolean {
        val lower = line.lowercase(Locale.US)
        return lower.contains("end-to-end encrypted") ||
            lower.contains("changed the subject") ||
            lower.contains("security code") ||
            lower.contains("disappearing messages")
    }
}
