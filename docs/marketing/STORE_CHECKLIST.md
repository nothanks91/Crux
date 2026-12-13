# Crux Distribution & Store Submission Checklist

**App Name:** Crux  
**Package ID:** `com.crux.launcher`  
**License:** GNU GPL v3.0  
**Repository:** https://github.com/nothanks91/Crux  
**Website & Demo:** https://nothanks91.github.io/Crux/  
**Press Kit:** https://nothanks91.github.io/Crux/press.html  
**Fastlane Metadata:** `fastlane/metadata/android/` (10 locales ready)

---

## Tier 1: FOSS & Power-User Android Ecosystems

| # | Channel | Cost | URL / Submission Path | Requirements & Notes | Status |
|---|---|---|---|---|---|
| 1 | **GitHub Releases + jsDelivr** | Free | https://github.com/nothanks91/Crux/releases | Already live via `.github/workflows/release.yml`. Attach signed `Crux-X.Y.Z.apk` + optional `Crux-beta.apk`. | [x] Live |
| 2 | **Obtainium** | Free | https://apps.obtainium.imranr.dev/ | Direct 1-click link is live in `README.md` and `site/index.html`. Submit to the community crowdsourced repo list on GitHub if desired. | [ ] Submit to catalog |
| 3 | **IzzyOnDroid (F-Droid Repo)** | Free | https://codeberg.org/IzzyOnDroid/repodata/issues | Free Codeberg account. Use template in `docs/izzyondroid/SOLICITUD.md`. Uses your signed GitHub Release APK directly. Fast turnaround. | [ ] Open issue |
| 4 | **Official F-Droid (`fdroiddata`)** | Free | https://gitlab.com/fdroid/fdroiddata | Free GitLab account. Fork `fdroiddata`, copy `docs/fdroid/com.crux.launcher.yml` to `metadata/com.crux.launcher.yml` (update `commit:` to release tag SHA), and open MR using `docs/fdroid/MERGE_REQUEST.md`. | [ ] Open MR |
| 5 | **Self-Hosted F-Droid Repo (Pages)** | Free | https://github.com/marketplace/actions/fdroid-repo | Optional GitHub Action publishing an instant F-Droid repo at `https://nothanks91.github.io/Crux/fdroid/repo` for fast release + beta updates. | [ ] Optional setup |
| 6 | **OpenAPK** | Free | https://www.openapk.net/ | Indexes GitHub FOSS Android APKs; submit repo URL for SEO discovery. | [ ] Submit |

---

## Tier 2: Mainstream & Regional App Stores

| # | Channel | Cost | URL / Developer Portal | Build / Requirements & Notes | Status |
|---|---|---|---|---|---|
| 7 | **Google Play Store** | $25 one-time | https://play.google.com/console | Build with `./gradlew bundleRelease -Pplay` (`minSdk 23`, `targetSdk 36`). New personal accounts require 12+ closed testers opted in for 14 days (recruit from `r/AndroidClosedTesting`, `r/AndroidHeadUnits`, XDA, Telegram). Categories: **Auto & Vehicles** or **Personalization**. | [ ] Enroll & closed beta |
| 8 | **RuStore (Russia & CIS)** | Free | https://console.rustore.ru/ | Huge market for FYT/Teyes/Mekede head units. `ru-RU` Fastlane metadata is ready (`fastlane/metadata/android/ru-RU/`). Upload signed release APK (`minSdk 16`). | [ ] Submit APK |
| 9 | **Huawei AppGallery** | Free | https://developer.huawei.com/consumer/en/console | Strong across MENA, Turkey, LATAM, Europe, and non-GMS units. Upload signed APK + `featureGraphic.png` (`1024×500`) + screenshots. | [ ] Submit APK |
| 10 | **Amazon Appstore** | Free | https://developer.amazon.com/apps-and-games | Captures DIY users mounting Amazon Fire Tablets as car dashboards. Verify `minSdk 16` APK passes Amazon App Testing Tool. | [ ] Submit APK |
| 11 | **Samsung Galaxy Store** | Free | https://seller.samsungapps.com/ | Captures Galaxy Tab dashboard builds and Android Auto companion users. | [ ] Submit APK |
| 12 | **Indus Appstore (India)** | Free | https://developer.indusappstore.com/ | High-growth Indian Android store (`hi-IN` & `en-US` metadata ready). | [ ] Submit APK |
| 13 | **Xiaomi GetApps** | Free | https://global.app.mi.com/ | Popular across India, Indonesia, Russia, and budget Android devices. | [ ] Submit APK |

---

## Tier 3: Sideload & APK Portals (Direct Head-Unit Discovery)

Claim `com.crux.launcher` officially so head-unit owners without Google Play never download tampered APKs:

| # | Channel | Cost | URL / Developer Portal | Notes | Status |
|---|---|---|---|---|---|
| 14 | **Aptoide** | Free | https://www.aptoide.com/en/developers | Frequently pre-installed on Chinese Android head units. Upload official signed APK. | [ ] Claim & upload |
| 15 | **Uptodown** | Free | https://developer.uptodown.com/ | Massive global organic traffic (EN, ES, AR, PT, ID). Official Dev Console upload. | [ ] Claim & upload |
| 16 | **APKPure** | Free | https://developer.apkpure.com/ | Claim developer ownership for `com.crux.launcher` to publish verified APKs. | [ ] Claim & upload |
| 17 | **APKMirror** | Free | https://www.apkmirror.com/apk-upload/ | Submit each GitHub release APK for cryptographic signature verification. | [ ] Upload APK |

---

## Tier 4: Software Directories & Curated Lists (Long-Term SEO)

| # | Channel | Cost | URL | Recommended Positioning / Tags | Status |
|---|---|---|---|---|---|
| 18 | **AlternativeTo** | Free | https://alternativeto.net/ | Add **Crux** as Free + Open Source (GPL-3.0) Android alternative to: *Agama Car Launcher*, *CarWebGuru*, *FCC Car Launcher*, *Car Launcher Pro*, *DuduOS*, *Headunit Reloaded*. | [ ] Add listing |
| 19 | **Product Hunt** | Free | https://www.producthunt.com/ | Launch on Tuesday–Thursday 00:01 PT with demo GIF/video and Maker Comment from `LAUNCH_POSTS.md`. | [ ] Schedule launch |
| 20 | **GitHub Awesome Lists** | Free | Search `awesome-android`, `awesome-foss-apps`, `awesome-automotive` | Open clean 1-line PRs adding Crux under Launchers / Automotive / Navigation. | [ ] Open PRs |

---

## GitHub Repository Hygiene Checklist (Do in GitHub Web UI)
- [ ] Add GitHub Repository Topics: `android-head-unit`, `car-launcher`, `adas`, `obd2`, `offline-maps`, `mapsforge`, `fyt`, `uis7862`, `android-auto`, `open-source`, `gplv3`
- [ ] Set Repository Website URL to `https://nothanks91.github.io/Crux/`
- [ ] Enable GitHub Pages from **GitHub Actions** (`Settings → Pages → Source: GitHub Actions`) so `.github/workflows/pages.yml` deploys `site/` automatically.
- [ ] Enable **GitHub Discussions** (`General`, `Compatibility Reports`, `Themes & Setups`, `Translations`) so non-developer users can share dashboard photos and head-unit model reports.
