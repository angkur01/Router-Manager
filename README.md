# Router Manager

Router Manager is an Android companion for accessing and managing a TP-Link router from the same local Wi-Fi network. This fork adds a native dashboard and an on-device TP-Link legacy CGI adapter while keeping the original router web portal available.

## Features

- Detects the current network gateway and lets you edit the router's local address.
- Connects directly from Android to supported TP-Link legacy firmware exposing `/cgi_gdpr`.
- Shows router model, firmware, hardware version, uptime, WAN connection status, Wi-Fi state, SSID and channel when reported by the router.
- Lists DHCP leases and Wi-Fi-associated devices, merging matching MAC addresses.
- Displays device IP/MAC/hostname and router-reported packet counters where available.
- Offers confirmed Wi-Fi enable/disable and router reboot actions.
- Keeps the original router WebView for vendor pages such as Traffic Statistics and Bandwidth Control.
- Encrypts the saved router password with Android Keystore AES-GCM. Credentials are stored on-device and are not sent to GitHub or a cloud backend.
- Works on demand: no background service, remote server or always-on PC is required.

## Router compatibility

The initial adapter targets TP-Link legacy web firmware used by models such as TL-WR841N V13/V14 that expose the `/cgi_gdpr` interface. Firmware revisions and regional builds can differ. The app reports unavailable sections rather than inventing data.

The target device used during development is a **TP-Link TL-WR841N V14**. Compatibility still needs to be confirmed against the owner's physical router; building the APK cannot prove a live router login from GitHub Actions.

### Bandwidth and traffic statistics

The WR841N firmware provides its own Traffic Statistics and Bandwidth Control pages. Open **Router admin** in the app and navigate to the router's relevant pages to inspect per-device totals or configure IP-based limits. The native dashboard does not claim to show real-time Mbps when the router API does not provide a verified rate.

## Build

The project uses the Gradle wrapper, Android Gradle Plugin 8.10.1, Gradle 8.11.1 and JDK 17.

```bash
./gradlew testDebugUnitTest assembleDebug
```

The debug APK is generated at:

`app/build/outputs/apk/debug/app-debug.apk`

A GitHub Actions workflow builds the debug APK on every push to `main` and uploads it as the `Router-Manager-debug-apk` workflow artifact. It can also be started manually from the Actions tab.

## First launch

1. Connect the Android phone to the same Wi-Fi network as the router.
2. Open Router Manager.
3. Enter the router's local address (for example, `192.168.0.1`), web-admin username and password.
4. Save and open the dashboard.
5. Use **Refresh router data** to retrieve the current router snapshot.

Router credentials are encrypted using the Android Keystore on the phone. Do not share the router password or commit it to the repository.

## Security notes

- Router communication is local to the phone's current network and uses the router's stock HTTP interface.
- Use the app only with routers you own or are authorized to administer.
- Wi-Fi disable and reboot actions require in-app confirmation because they interrupt connectivity.
- Router stock firmware may use HTTP. The app does not expose a remote management service or tunnel the admin interface to the public internet.
- Do not install APKs from untrusted sources. Prefer the APK produced by this repository's GitHub Actions workflow.

## Attribution and license

This fork retains the upstream RouterManager project's personal, non-commercial use license and attribution. See [LICENSE](LICENSE).

The TP-Link legacy protocol adapter was independently implemented for this fork with reference to the publicly available protocol research and compatibility notes in [Smeagolworms4/tp-link-legacy-api](https://github.com/Smeagolworms4/tp-link-legacy-api). Its MIT license notice is included in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
