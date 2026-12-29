package com.airi.assistant.attachments

/**
 * Next steps shipped inside every generated app archive. AIRI delivers source code and is not
 * required to build it, so the guide is deterministic instead of relying on the model to write one.
 */
internal object AppBuildGuide {
    const val FILE_NAME = "AIRI_BUILD_GUIDE.md"

    fun forFiles(paths: Collection<String>): String {
        val gradle = paths.firstOrNull { it.substringAfterLast('/').startsWith("settings.gradle") }
            ?: return """# الخطوات التالية / Next steps

هذا مشروع مصدري لم يُبنَ ولم يُختبر. افتح ملف README إن وُجد، ثم افتح المجلد في محرر يناسب لغة المشروع.
This is source code that has not been built or tested. Read the README if present, then open the folder in an editor that suits its language.
"""
        val dir = gradle.substringBeforeLast('/', ".")
        return """# الخطوات التالية / Next steps

هذا مشروع Android مصدري، وليس ملف APK، ولم يُبنَ أو يُختبر بعد.
This is Android source code, not an APK, and it has not been built or tested.

## Android Studio

1. فك الضغط ثم افتح المجلد `$dir` / Unzip, then open the folder `$dir`.
2. انتظر مزامنة Gradle / Wait for Gradle sync.
3. Build ← Build APK(s).

## GitHub Actions (اختياري / optional)

ارفع المشروع إلى مستودع، وأضف `.github/workflows/apk.yml`:
Push the project to a repository and add `.github/workflows/apk.yml`:

```yaml
name: APK
on: workflow_dispatch
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: '17' }
      - uses: gradle/actions/setup-gradle@v4
        with: { gradle-version: '8.9' }
      - run: gradle -p "$dir" assembleDebug
      - uses: actions/upload-artifact@v4
        with: { name: debug-apk, path: '**/*.apk' }
```

إن فشل البناء، أرسل نص الخطأ إلى AIRI. قد يلزم تغيير إصدار Gradle ليوافق المشروع.
If the build fails, send AIRI the error. The Gradle version may need to match the project.
"""
    }
}
