# Android device-driver architecture

WHOOP devices use the dedicated historical sync and live path in
[WhoopBleClient](../android/app/src/main/java/com/noop/ble/WhoopBleClient.kt). The app resolves
the active registered WHOOP family before decoding or issuing a command.

[LiveHrSource](../android/app/src/main/java/com/noop/ble/LiveHrSource.kt) is the lifecycle
interface for experimental live sources. [SourceCoordinator](../android/app/src/main/java/com/noop/ble/SourceCoordinator.kt)
controls their lifecycle when the user selects a device. It stops the outgoing source
before switching ownership. Oura has a dedicated live source, protocol decoders and history
drain handling. Standard Bluetooth HR adapters use the standard HR service.

Use the device registry to select the source and attribute measurements. Keep device-specific
BLE details with the driver, and keep decoding and scoring independent of Android Bluetooth
APIs. Persist data under the registry's logical ID. Document an experimental source's
tested hardware and available streams before expanding its status.

See the [roadmap](DEVICE_SUPPORT_ROADMAP.md) and [BLE safety contract](CONTRIBUTING.md#the-ble-safety-contract).
