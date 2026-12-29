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

## Once: the download page
1. In the repository's **Settings > Pages**, set **Source** to **GitHub Actions**.
2. Publish the page as described in "Every release", step 5.

## Every release
1. In a pull request, set the new `kantropa.version`. Merge it when CI passes.
2. Tag it:
   ```sh
   git checkout main && git pull
   git tag v0.1.0 && git push origin v0.1.0
   ```
3. When the **Release** workflow finishes, open the draft under **Releases**. Install its APK on a phone, over the previous version, and play one song with a guest.
4. Edit the notes and click **Publish release**. Check that it has `kantropa.apk`: the download page's button needs it.
5. If `site/` changed, or for the first release with `kantropa.apk` (v0.2.0): run **Actions > Pages > Run workflow**, then test the button on <https://freepeace13.github.io/kantropa/>. The first time, also link the README's install step 1 to that page.
6. Tell installed copies: in a pull request, set `app.latest` in `config/youtube.json` to the new version and raise `revision` by one. Not before step 4, or people are sent to a page without the new APK. Raise `app.minimum` only when older versions really can't play songs.

## When YouTube breaks something
Installed copies (v0.2.0 and later) read `config/youtube.json` from `main`, so **merging a change to it publishes it**. GitHub may serve the old file for a few more minutes. It can change client profiles, the search version and the known karaoke channels. PO tokens, signature decoding or a new response format need a release.

1. Run the probe in `karaoke-poc` from a home or mobile connection to find values that work.
2. Edit `config/youtube.json` and raise `revision` by one. Make the same change in `karaoke-poc/probe/innertube.mjs`.
3. Open a pull request. CI checks the values and refuses a change without a higher `revision`. If another settings change merged meanwhile, update the branch and raise `revision` again: phones that have a revision ignore a second file with the same one.
4. Play one song with a development build of that branch, then merge.

**To undo a change,** publish the old values with a higher `revision`. Apps ignore a lower one.

Optional fields can be added to the file at any time. A breaking change goes in a new file, `config/youtube-2.json`, and the old one stays for older apps.

Anyone who can change `main` can change these settings on every phone, so keep two-factor authentication on and require pull requests on `main`.

## If a release is bad
Don't replace a published APK or move its tag. Fix the problem and release the next Z version. If the bad one is harmful, delete its release so nobody else downloads it.
