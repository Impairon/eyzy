# Android release signing

The release workflow builds a signed APK and Android App Bundle. The signing key is supplied only through GitHub Actions secrets; never commit the keystore or its passwords to this repository.

## Required repository secrets

Add these under **Settings → Secrets and variables → Actions**:

- `ANDROID_KEYSTORE_BASE64`: base64-encoded JKS or PKCS12 keystore
- `ANDROID_KEYSTORE_PASSWORD`: keystore password
- `ANDROID_KEY_ALIAS`: signing key alias
- `ANDROID_KEY_PASSWORD`: signing key password

On Linux, encode the keystore without line wrapping:

```sh
base64 -w0 /secure/path/swizy-release.keystore
```

Copy that output into `ANDROID_KEYSTORE_BASE64`. Keep the original keystore in a secure backup outside the repository.

## Run a release

After the four secrets are configured, use **Actions → Android release → Run workflow** to build and upload APK/AAB artifacts. Pushing a version tag such as `v1.7.0` also runs the workflow and publishes the artifacts as a GitHub Release.

The workflow fails before building if any signing secret is missing. Normal CI still builds an unsigned release APK so the release variant is continuously compile-checked without exposing signing credentials.
