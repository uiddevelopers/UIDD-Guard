package com.uidd.guard

import java.net.URLDecoder
import java.util.Locale

/** Turns text read from a screen into: websites, AI tools, searches, apps, files, code, contacts. */
object ScreenIntel {
    private data class Svc(val name: String, val category: String, val keys: List<String>)

    private val SERVICES = listOf(
        Svc("ChatGPT (OpenAI)", "AI assistant", listOf("chatgpt", "openai", "ask chatgpt", "message chatgpt", "chat.openai")),
        Svc("Claude (Anthropic)", "AI assistant", listOf("claude.ai", "claude", "anthropic")),
        Svc("Gemini (Google)", "AI assistant", listOf("gemini", "ask gemini", "bard")),
        Svc("Microsoft Copilot", "AI assistant", listOf("copilot")),
        Svc("Perplexity", "AI assistant", listOf("perplexity")),
        Svc("DeepSeek", "AI assistant", listOf("deepseek")),
        Svc("Grok (xAI)", "AI assistant", listOf("grok")),
        Svc("Midjourney", "AI image tool", listOf("midjourney")),
        Svc("Poe", "AI assistant", listOf("poe.com")),
        Svc("Google Search", "Search engine", listOf("google search", "google.com/search")),
        Svc("Bing", "Search engine", listOf("bing.com", "microsoft bing")),
        Svc("YouTube", "Video", listOf("youtube", "youtu.be")),
        Svc("Netflix", "Video", listOf("netflix")),
        Svc("Facebook", "Social media", listOf("facebook", "fb.com")),
        Svc("Instagram", "Social media", listOf("instagram")),
        Svc("TikTok", "Social media", listOf("tiktok")),
        Svc("X / Twitter", "Social media", listOf("twitter", "x.com")),
        Svc("LinkedIn", "Social media", listOf("linkedin")),
        Svc("Reddit", "Social media", listOf("reddit")),
        Svc("WhatsApp", "Messaging", listOf("whatsapp")),
        Svc("Telegram", "Messaging", listOf("telegram", "t.me/")),
        Svc("Messenger", "Messaging", listOf("messenger")),
        Svc("Discord", "Messaging", listOf("discord")),
        Svc("Signal", "Messaging", listOf("signal")),
        Svc("Gmail", "Email", listOf("gmail", "mail.google")),
        Svc("Outlook", "Email", listOf("outlook", "hotmail", "live.com")),
        Svc("GitHub", "Developer", listOf("github")),
        Svc("Stack Overflow", "Developer", listOf("stackoverflow", "stack overflow")),
        Svc("Google Drive / Docs", "Cloud & documents", listOf("drive.google", "docs.google", "google docs", "google drive", "google sheets")),
        Svc("Canva", "Design", listOf("canva")),
        Svc("Figma", "Design", listOf("figma")),
        Svc("Zoom", "Meetings", listOf("zoom.us", "zoom meeting")),
        Svc("Microsoft Teams", "Meetings", listOf("microsoft teams", "teams.microsoft")),
        Svc("Wikipedia", "Reference", listOf("wikipedia")),
        Svc("Daraz", "Shopping", listOf("daraz")),
        Svc("Amazon", "Shopping", listOf("amazon")),
        Svc("eBay", "Shopping", listOf("ebay")),
        Svc("PayPal", "Payments", listOf("paypal")),
        Svc("Banking site", "Banking", listOf("online banking", "sampath", "commercial bank", "combank", "hnb", "peoples bank", "people's bank", "boc.lk", "nsb", "ndb bank", "seylan")),
        Svc("Wireshark", "Security tool", listOf("wireshark")),
        Svc("Kali / pentest tools", "Security tool", listOf("kali", "metasploit", "burp suite", "nmap", "hydra", "sqlmap")),
        Svc("Visual Studio Code", "Developer", listOf("visual studio code", "vs code")),
        Svc("Packet Tracer", "Networking", listOf("packet tracer")),
        Svc("Spotify", "Music", listOf("spotify")),
    )
    private val BROWSERS = mapOf("Google Chrome" to listOf("chrome"), "Microsoft Edge" to listOf("edge"), "Mozilla Firefox" to listOf("firefox"),
        "Brave" to listOf("brave"), "Opera" to listOf("opera"), "Safari" to listOf("safari"))
    private val AI_HINTS = mapOf("ChatGPT (OpenAI)" to listOf("new chat", "ask anything", "think", "upgrade", "searchgpt", "gpts", "codex"),
        "Claude (Anthropic)" to listOf("how can i help you today"), "Gemini (Google)" to listOf("hello, ", "gem manager"))

    private val URL_RE = Regex("""(?i)\b((?:https?://)?(?:www\.)?[a-z0-9][a-z0-9-]{1,62}(?:\.[a-z0-9-]{2,63})*\.(?:com|org|net|io|ai|lk|gov|edu|co|me|dev|app|info|xyz|ru|cn|uk|in|tv|gg|ly|us|be|to|so|site|online|store|tech|cloud)(?::\d{2,5})?(?:/[^\s"'<>]*)?)""")
    private val EMAIL_RE = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val PHONE_RE = Regex("""(?:\+94|0)\s?7\d[\s-]?\d{3}[\s-]?\d{4}|\+\d{1,3}[\s-]?\d{2,4}[\s-]?\d{3,4}[\s-]?\d{3,4}""")
    private val IP_RE = Regex("""\b(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}\b""")
    private val MONEY_RE = Regex("""(?i)(?:LKR|Rs\.?|USD|\$|€|£|INR)\s?\d[\d,]*(?:\.\d+)?""")
    private val FILE_RE = Regex("""(?i)\b[\w\-()\[\] ]{1,60}\.(pdf|docx?|xlsx?|pptx?|txt|csv|zip|rar|7z|apk|exe|msi|py|js|java|kt|html|php|sql|png|jpe?g|mp4|mp3|iso)\b""")
    private val CODE_HINTS = mapOf(
        "Python" to listOf("print(", "def ", "import ", "elif ", "self.", "__init__"),
        "JavaScript / TypeScript" to listOf("const ", "let ", "function(", "=>", "console.log", "document."),
        "Java / Kotlin" to listOf("public class", "fun ", "val ", "System.out", "private void"),
        "HTML / CSS" to listOf("<div", "</", "class=\"", "{color", "<html"),
        "SQL" to listOf("select ", " from ", "insert into", "where "),
        "Shell / terminal" to listOf("sudo ", "$ ", "apt ", "cd /", "ls -", "nmap ", "ping "),
    )

    fun analyse(lines: List<String>): List<Pair<String, List<String>>> {
        val text = lines.joinToString("\n")
        val low = text.lowercase(Locale.ROOT)
        val out = ArrayList<Pair<String, List<String>>>()

        val urls = URL_RE.findAll(text).map { it.value.trimEnd('.', ',', ')') }
            .filter { it.length >= 5 && !it.first().isDigit() }.distinctBy { it.lowercase(Locale.ROOT) }.take(20).toList()
        val urlLow = urls.joinToString(" ").lowercase(Locale.ROOT)

        val svcs = SERVICES.filter { s -> s.keys.any { k -> low.contains(k) || urlLow.contains(k) } }
        val ai = svcs.filter { it.category.startsWith("AI") }.map { it.name }.toMutableSet()
        for ((name, hints) in AI_HINTS) if (name !in ai && hints.count { low.contains(it) } >= 2) ai += "$name (likely, from page layout)"
        if (ai.isNotEmpty()) out += "🤖 AI tools in use" to ai.toList()

        val browser = BROWSERS.filter { (_, k) -> k.any { low.contains(it) } }.keys.toList()
        val hasUrlBar = urls.isNotEmpty()
        if (browser.isNotEmpty() || hasUrlBar) out += "🌐 Browser" to listOf(
            (browser.ifEmpty { listOf("A web browser") }).joinToString(", ") + if (hasUrlBar) " with an address bar visible" else "")
        if (urls.isNotEmpty()) out += "🔗 Websites / URLs" to urls.map { u -> linkRisk(u)?.let { "$u  ⚠ $it" } ?: u }

        val searches = searchQueries(text, urls)
        if (searches.isNotEmpty()) out += "🔎 Searches" to searches

        val others = svcs.filter { !it.category.startsWith("AI") }
        if (others.isNotEmpty()) out += "🧩 Apps & services seen" to others.groupBy { it.category }.map { (c, l) -> "$c: " + l.joinToString(", ") { it.name } }

        val titles = lines.filter { l -> l.length in 6..90 && (l.contains(" - ") || l.contains(" | ")) &&
            listOf("chrome", "edge", "firefox", "youtube", "google", "word", "excel", "visual studio", "chatgpt", "gmail").any { l.lowercase(Locale.ROOT).contains(it) } }.distinct().take(8)
        if (titles.isNotEmpty()) out += "🪟 Window / tab titles" to titles

        val files = FILE_RE.findAll(text).map { it.value.trim() }.distinctBy { it.lowercase(Locale.ROOT) }.take(15).toList()
        if (files.isNotEmpty()) out += "📁 Files & documents visible" to files

        val code = CODE_HINTS.filter { (_, k) -> k.count { low.contains(it.lowercase(Locale.ROOT)) } >= 2 }.keys.toList()
        if (code.isNotEmpty()) out += "💻 Code on screen" to listOf("Looks like: " + code.joinToString(", "))

        val contacts = (EMAIL_RE.findAll(text).map { "Email: ${it.value}" } + PHONE_RE.findAll(text).map { "Phone: ${it.value.trim()}" } +
            IP_RE.findAll(text).map { "IP address: ${it.value}" }).distinct().take(12).toList()
        if (contacts.isNotEmpty()) out += "📇 Emails, phones & IPs" to contacts

        val money = MONEY_RE.findAll(text).map { it.value.trim() }.distinct().take(8).toList()
        if (money.isNotEmpty()) out += "💰 Prices / amounts" to money
        return out
    }

    private fun searchQueries(text: String, urls: List<String>): List<String> {
        val q = LinkedHashSet<String>()
        val p = Regex("""(?i)[?&](?:q|query|search_query|p|text)=([^&\s#]+)""")
        for (u in urls) p.find(u)?.let { m ->
            try { q += URLDecoder.decode(m.groupValues[1], "UTF-8").replace('+', ' ') } catch (_: Exception) { q += m.groupValues[1] }
        }
        Regex("""(?im)^(.{3,80}?)\s+-\s+(Google Search|Bing|YouTube|Search)\s*$""").findAll(text).forEach { q += it.groupValues[1].trim() }
        return q.take(6).toList()
    }

    fun linkRisk(v: String): String? {
        val s = v.lowercase(Locale.ROOT)
        return when {
            s.startsWith("http://") -> "not encrypted (http)"
            Regex("""https?://\d+\.\d+\.\d+\.\d+""").containsMatchIn(s) -> "uses a raw IP address"
            listOf("bit.ly", "tinyurl", "t.co/", "is.gd", "cutt.ly", "rb.gy", "shorturl").any { s.contains(it) } -> "shortened link hides the real site"
            s.contains("@") || s.contains("xn--") -> "possible look-alike/obfuscated address"
            Regex("""(paypa1|g00gle|faceb00k|micros0ft|app1e|amaz0n)""").containsMatchIn(s) -> "look-alike brand name (phishing?)"
            else -> null
        }
    }
}
