package dev.shaaban.relay

enum class RelayEnvironment(
    val lanPort: Int,
    val bonjourServiceType: String,
    val bleServiceUuid: String,
    val bleMacToPhoneUuid: String,
    val blePhoneToMacUuid: String,
) {
    PRODUCTION(
        lanPort = 43_921,
        bonjourServiceType = "_relay._tcp",
        bleServiceUuid = "7f4b0001-6a5b-4c4e-9a35-6a8bc53d2f10",
        bleMacToPhoneUuid = "7f4b0002-6a5b-4c4e-9a35-6a8bc53d2f10",
        blePhoneToMacUuid = "7f4b0003-6a5b-4c4e-9a35-6a8bc53d2f10",
    ),
    DEV(
        lanPort = 43_922,
        bonjourServiceType = "_relaydev._tcp",
        bleServiceUuid = "7f4b1001-6a5b-4c4e-9a35-6a8bc53d2f10",
        bleMacToPhoneUuid = "7f4b1002-6a5b-4c4e-9a35-6a8bc53d2f10",
        blePhoneToMacUuid = "7f4b1003-6a5b-4c4e-9a35-6a8bc53d2f10",
    ),
}
