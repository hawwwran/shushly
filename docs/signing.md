# The release signing key

Android replaces an installed app only by an APK signed with the same key. Every release of
Shushly is signed with one key, and losing it means no installed app can be updated again: each
phone would have to uninstall the app and install a build signed with a new key. Uninstalling
deletes the settings, the stored OpenAI key, the per-app choices and the decision history, and
the notification access and Do Not Disturb access have to be granted again.

Debug builds (`com.hawwwran.shushly.debug`) are another app, signed with the computer's own
debug key.

## Identity

| Field | Value |
|---|---|
| Keystore | `keystore.jks`, PKCS12 |
| Alias | `shushly` |
| Owner | `CN=Shushly, O=hawwwran` |
| Algorithm | RSA 4096, SHA384withRSA |
| Created | 2026-12-01 |
| Valid until | 2054-04-18 |
| Certificate SHA-256 | `80:F5:89:76:C5:32:AB:CE:47:B5:63:E8:48:A1:64:88:9C:6D:83:E9:78:1D:5D:43:20:31:AE:BF:2D:65:C1:B4` |
| File SHA-256 | `37ea9c9897694650d8c251a51878759311dac8d641dbe924f7a2b1b179a2f2dd` |

A PKCS12 keystore has one password for the store and the key, so `SHUSHLY_KEYSTORE_PASSWORD`
and `SHUSHLY_KEY_PASSWORD` hold the same value.

## Where it lives

| What | Where |
|---|---|
| `keystore.jks` | The root of this checkout. Git ignores it (`*.jks`). |
| The password | `~/.gradle/gradle.properties` (mode 600): `SHUSHLY_KEYSTORE_PASSWORD`, `SHUSHLY_KEY_ALIAS`, `SHUSHLY_KEY_PASSWORD`. |
| The backup of both | KeePass. |

Neither is in the repository or on GitHub. Releases are built and signed on this computer only,
by the release script (`.project-manager/release`), which checks the certificate before anything
is pushed.

## Google's developer verification

The package name `com.hawwwran.shushly` has to be registered with the certificate SHA-256 above
in Google's Android developer verification (the Packages page of the developer console). Where
that is enforced, a certified phone installs an unregistered app only through Android's "advanced
flow" or over adb. A new key needs a new registration.

## Checking a build

```bash
apksigner=$(ls ~/Android/Sdk/build-tools/*/apksigner | sort -V | tail -n 1)
"$apksigner" verify --print-certs app/build/outputs/apk/release/app-release.apk
```

It must print the certificate SHA-256 from the table, in lower case and without colons:

```
Signer #1 certificate DN: CN=Shushly, O=hawwwran
Signer #1 certificate SHA-256 digest: 80f58976c532abce47b563e848a164889c6d83e9781d5d432031aebf2d65c1b4
```

## A new computer

1. Save `keystore.jks` from KeePass into the root of the checkout, `chmod 600` it, and compare
   `sha256sum keystore.jks` with the table.
2. Add the three `SHUSHLY_` lines to `~/.gradle/gradle.properties` and `chmod 600` that file.
3. `.project-manager/release check app` says whether the key, the JDK and the Android SDK are in
   place.

## If the key leaks or is lost

A leaked key lets its holder build an APK the phones accept as an update, but only if they can
also publish it as a release of this repository or into the hwnhub channel, or talk someone into
installing it by hand. Either way the answer is a new key:

1. Move the old `keystore.jks`, if it is still there, out of the checkout: keytool would open it
   with the new password and stop. Out of the checkout, not renamed in place: `.gitignore`
   does not cover a name like `keystore.jks.old`.
2. Generate the new key. The password goes to keytool through the environment, not on its
   command line. The umask makes keytool create the keystore private (mode 600). The
   parentheses run it all in a subshell, so neither the umask nor `SHUSHLY_NEW_PASSWORD` stays
   set afterwards. The last lines print the new certificate's dates and SHA-256 and, once,
   the password; when keytool fails, no password is printed:

   ```bash
   (
       umask 077
       export SHUSHLY_NEW_PASSWORD=$(openssl rand -hex 24)
       keytool -genkeypair -keystore keystore.jks -storetype PKCS12 -alias shushly \
           -keyalg RSA -keysize 4096 -validity 10000 \
           -dname "CN=Shushly, O=hawwwran" -storepass:env SHUSHLY_NEW_PASSWORD &&
           keytool -list -v -keystore keystore.jks -storepass:env SHUSHLY_NEW_PASSWORD |
               grep -E 'Valid from|SHA256:' &&
           echo "$SHUSHLY_NEW_PASSWORD"
   )
   ```

3. Put the password into `SHUSHLY_KEYSTORE_PASSWORD` and `SHUSHLY_KEY_PASSWORD` in
   `~/.gradle/gradle.properties`, and the keystore and the password into KeePass
   as a new entry, the old one marked as replaced.
4. Put the SHA-256 into `CERT_SHA256` in `.project-manager/release`, there in lower case and
   without the colons. On this page it goes into the table as printed and, in the lower-case
   form, into the expected output under "Checking a build"; the table also takes the file's
   SHA-256 (`sha256sum keystore.jks`) and the dates. Commit and push: a release runs the
   pushed script.
5. Register the package name with the new certificate with Google, release, and have every phone
   uninstall the app and install the new build.
