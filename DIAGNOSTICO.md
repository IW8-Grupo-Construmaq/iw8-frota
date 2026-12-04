# Diagnóstico do APK publicado

build-tools: /usr/local/lib/android/sdk/build-tools/37.0.0
```
-rw-r--r-- 1 runner runner 2944790 Dec  4 17:46 publicado.apk
5639599a58efc0cdb16e9bfc99da5b8bfe415722f3d02486e42a08b7578f51be  publicado.apk
--- zip
No errors detected in compressed data of publicado.apk.
--- badging
package: name='br.com.iw8construmaq.caminhao' versionCode='108' versionName='3.0.108' platformBuildVersionName='15' platformBuildVersionCode='35' compileSdkVersion='35' compileSdkVersionCodename='15'
minSdkVersion:'26'
targetSdkVersion:'35'
uses-permission: name='android.permission.INTERNET'
uses-permission: name='android.permission.ACCESS_NETWORK_STATE'
uses-permission: name='android.permission.ACCESS_FINE_LOCATION'
uses-permission: name='android.permission.ACCESS_COARSE_LOCATION'
uses-permission: name='android.permission.FOREGROUND_SERVICE'
uses-permission: name='android.permission.FOREGROUND_SERVICE_LOCATION'
uses-permission: name='android.permission.POST_NOTIFICATIONS'
uses-permission: name='android.permission.WAKE_LOCK'
uses-permission: name='android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS'
uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'
uses-permission: name='br.com.iw8construmaq.caminhao.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'
application-label:'Caminhão IW8'
application-label-af:'Caminhão IW8'
application-label-am:'Caminhão IW8'
application-label-ar:'Caminhão IW8'
application-label-as:'Caminhão IW8'
application-label-az:'Caminhão IW8'
application-label-be:'Caminhão IW8'
application-label-bg:'Caminhão IW8'
application-label-bn:'Caminhão IW8'
application-label-bs:'Caminhão IW8'
application-label-ca:'Caminhão IW8'
application-label-cs:'Caminhão IW8'
application-label-da:'Caminhão IW8'
application-label-de:'Caminhão IW8'
application-label-el:'Caminhão IW8'
application-label-en-AU:'Caminhão IW8'
application-label-en-CA:'Caminhão IW8'
application-label-en-GB:'Caminhão IW8'
application-label-en-IN:'Caminhão IW8'
application-label-en-XC:'Caminhão IW8'
application-label-es:'Caminhão IW8'
application-label-es-US:'Caminhão IW8'
application-label-et:'Caminhão IW8'
application-label-eu:'Caminhão IW8'
application-label-fa:'Caminhão IW8'
application-label-fi:'Caminhão IW8'
--- apksigner
WARNING: A restricted method in java.lang.System has been called
WARNING: java.lang.System::loadLibrary has been called by org.conscrypt.NativeLibraryUtil in an unnamed module (file:/usr/local/lib/android/sdk/build-tools/37.0.0/lib/apksigner.jar)
WARNING: Use --enable-native-access=ALL-UNNAMED to avoid a warning for callers in this module
WARNING: Restricted methods will be blocked in a future release unless native access is enabled

Verifies
Verified using v1 scheme (JAR signing): false
Verified using v2 scheme (APK Signature Scheme v2): true
Verified using v3 scheme (APK Signature Scheme v3): false
Verified using v3.1 scheme (APK Signature Scheme v3.1): false
Verified using v3.2 scheme (APK Signature Scheme v3.2): false
Verified using v4 scheme (APK Signature Scheme v4): false
Verified for SourceStamp: false
Number of signers: 1
V2 Signer: certificate DN: CN=IW8 Construmaq, O=IW8 Construmaq, C=BR
V2 Signer: certificate SHA-256 digest: 638514cef2bb145fd9ec08c35db1fd0f0da6eefa4d81d4d5980f619a5375bd83
V2 Signer: certificate SHA-1 digest: 7010ae459274ed4c61c14d685446194cf82ad475
V2 Signer: certificate MD5 digest: feb50778ef5f79f5b4489ccb5b400b77
V2 Signer: key algorithm: RSA
V2 Signer: key size (bits): 4096
V2 Signer: public key SHA-256 digest: a2ce9db25b350f73193d48a052a94670dc421d6e622b3d925f6bc4e86f998dd7
V2 Signer: public key SHA-1 digest: 84766b3d867fa2c48c0124e5657d99238d4eb633
V2 Signer: public key MD5 digest: f4bda3cf99093fe3d93b9b452a7a489f
--- zipalign
 2734308 res/zL.png (OK)
 2734556 res/zw.9.png (OK)
 2736108 res/zz.png (OK)
 2737036 resources.arsc (OK)
Verification successful
--- arquivos nativos/estranhos
--- manifest (testOnly, debuggable)
        A: http://schemas.android.com/apk/res/android:minSdkVersion(0x0101020c)=26
        A: http://schemas.android.com/apk/res/android:targetSdkVersion(0x01010270)=35
```
