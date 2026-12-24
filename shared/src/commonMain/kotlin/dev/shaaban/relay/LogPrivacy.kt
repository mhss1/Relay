package dev.shaaban.relay

private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}(\d{1,3})\b""")
private val IPV6 = Regex("""(?<![\w:.])(?:[0-9A-Fa-f]{0,4}:){2,7}([0-9A-Fa-f]{1,4})(?![\w:])(?:%\w+)?""")

fun maskAddresses(message: String): String = message
    .replace(IPV4, "x.x.x.$1")
    .replace(IPV6, "x::$1")
