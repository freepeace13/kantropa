# Releasing Kantropa

Pushing a version tag builds a signed APK and puts it in a **draft** GitHub release. Nothing is public until you publish the draft.

## Versions
- The version is `kantropa.version` in `gradle.properties`, as `X.Y.Z`. The tag is the same with a `v`: `v0.1.0`. CI refuses a tag that doesn't match or isn't on `main`.
- **Z** for fixes, **Y** for features, **X** for 1.0 and later big changes. Y and Z stay below 100.
- Android's version code comes from it (`1.4.2` → `10402`), so it always goes up. Phones refuse to go back to a lower one.

## Once: the signing key
Every release must be signed with the same key. **If you lose it, nobody can update:** they have to uninstall first.

1. Create it outside the repository. Pick a long password when asked:
   ```sh
   keytool -genkeypair -v -keystore ~/kantropa-release.jks -storetype PKCS12 \
     -alias kantropa -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Kantropa"
   ```
2. Back up the file **and** the password in two places that aren't this computer.
3. Add both to the repository's Actions secrets. The second command asks for the password:
   ```sh
   base64 < ~/kantropa-release.jks | tr -d '\n' | gh secret set KANTROPA_KEYSTORE_BASE64 -R freepeace13/kantropa
   gh secret set KANTROPA_KEYSTORE_PASSWORD -R freepeace13/kantropa
   ```
4. Test it, once `release.yml` is on `main`. GitHub doesn't list a manually run workflow until it's on the default branch.
   1. Open the repository's **Actions** tab and pick **Release** in the list of workflows on the left. It's a workflow, not the Releases page.
   2. Click **Run workflow**, keep the branch on `main`, and confirm.
   3. When it finishes, download the signed APK from **Artifacts** on the run's page. This doesn't make a GitHub release.

## Every release
1. In a pull request, set the new `kantropa.version`. Merge it when CI passes.
2. Tag it:
   ```sh
   git checkout main && git pull
   git tag v0.1.0 && git push origin v0.1.0
   ```
3. When the **Release** workflow finishes, open the draft under **Releases**. Install its APK on a phone, over the previous version, and play one song with a guest.
4. Edit the notes and click **Publish release**.

## If a release is bad
Don't replace a published APK or move its tag. Fix the problem and release the next Z version. If the bad one is harmful, delete its release so nobody else downloads it.
