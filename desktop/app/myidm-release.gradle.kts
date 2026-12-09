// MyIDM (D-037): release builds carry the unpacked Chrome/Edge extension next to the app, in `extension/chrome`.
// Chrome and Edge do not install a self-signed .crx from outside their stores, so the extension is loaded with
// "Load unpacked" from the install folder; its fixed id (manifest "key") matches the app's native messaging host.
//
// Source: -Pmyidm.extensionDir=<built dist/chrome>, else the sibling extension repo's dist/chrome.
// Build the extension first (`npm run build:chrome`); without it the release has no extension (warning only).

val myidmAppName = "MyIDM" // same as getAppName() in buildSrc
val myidmExtensionSource: Provider<String> = providers.gradleProperty("myidm.extensionDir").orElse(
    rootProject.layout.projectDirectory.dir("../ab-download-manager-browser-integration/dist/chrome").asFile.path
)

val myidmCopyBrowserExtension = tasks.register("myidmCopyBrowserExtension") {
    description = "Copies the built browser extension into the release app folder"
    dependsOn("createReleaseDistributable")
    val appFolder = layout.buildDirectory.dir("compose/binaries/main-release/app/$myidmAppName")
    inputs.property("extensionSource", myidmExtensionSource)
    doLast {
        val source = File(myidmExtensionSource.get())
        val target = appFolder.get().asFile.resolve("extension/chrome")
        target.deleteRecursively()
        if (!source.resolve("manifest.json").isFile) {
            logger.warn("MyIDM: no built extension at $source (run `npm run build:chrome`); release has no extension")
            return@doLast
        }
        source.copyRecursively(target, overwrite = true)
        target.parentFile.resolve("README.txt").writeText(
            """
            MyIDM browser extension (Chrome / Edge)

            1. Open chrome://extensions (Edge: edge://extensions).
            2. Turn on "Developer mode".
            3. Click "Load unpacked" and choose this folder's "chrome" folder.
            4. Turn off the store extension "AB Download Manager Browser Integration", if you have it,
               so only one extension catches downloads.

            The extension id must be aodbldaikfcepegiaknmifjeflkemjbo.
            After installing a new MyIDM version, press the reload icon on the extension's card.
            """.trimIndent().replace("\n", "\r\n") + "\r\n"
        )
        logger.lifecycle("MyIDM: browser extension copied to $target")
    }
}

tasks.named("postReleaseDistributable") {
    dependsOn(myidmCopyBrowserExtension)
}
