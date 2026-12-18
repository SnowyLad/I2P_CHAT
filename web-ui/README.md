# I2P Chat Web UI

`index.html` is the bundled web interface. When opened inside the Android app's WebView it uses the native `I2PChat` bridge to access the Kotlin engine and i2pd SAM session. Opened in an ordinary browser it runs in demo mode only: browser pages cannot create raw TCP connections to SAM at 127.0.0.1:7656.
