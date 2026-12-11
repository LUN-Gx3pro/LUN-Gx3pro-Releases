package app.x3pro.link

/** What [CarSession] needs from a link to the car, over USB or Wi-Fi. */
interface CarTransport {
    fun stop(reason: String = "stopped")
}
