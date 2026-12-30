package tv.aliosa

private const val DIGITS = "0123456789abcdef"

/** En hexadecimal, sin `String.format`: se hace por cada imagen y en el Chromecast se nota. */
fun ByteArray.hex() = buildString(size * 2) {
    for (b in this@hex) append(DIGITS[b.toInt() shr 4 and 15]).append(DIGITS[b.toInt() and 15])
}
