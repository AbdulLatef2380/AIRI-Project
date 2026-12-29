package com.airi.assistant.attachments

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Small dependency-free Android projects (plain Java, framework widgets) used as starting points. */
internal enum class AppTemplate(val title: String, val id: String, val hint: String) {
    TODO("قائمة مهام", "todo", "مهمة جديدة"),
    NOTES("دفتر ملاحظات", "notes", "ملاحظة جديدة"),
    EXPENSES("متتبع مصاريف", "expenses", "المبلغ"),
    STORE("متجر صغير", "store", "");

    fun files(): Map<String, String> = linkedMapOf(
        "$id/settings.gradle.kts" to """pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
include(":app")
""",
        "$id/build.gradle.kts" to "plugins { id(\"com.android.application\") version \"8.7.3\" apply false }\n",
        "$id/app/build.gradle.kts" to """plugins { id("com.android.application") }
android {
    namespace = "com.example.$id"
    compileSdk = 35
    defaultConfig { applicationId = "com.example.$id"; minSdk = 24; targetSdk = 35; versionCode = 1; versionName = "1.0" }
}
""",
        "$id/app/src/main/AndroidManifest.xml" to """<manifest xmlns:android="http://schemas.android.com/apk/res/android">
  <application android:label="$title" android:supportsRtl="true" android:theme="@android:style/Theme.Material.Light.NoActionBar">
    <activity android:name=".MainActivity" android:exported="true">
      <intent-filter>
        <action android:name="android.intent.action.MAIN"/>
        <category android:name="android.intent.category.LAUNCHER"/>
      </intent-filter>
    </activity>
  </application>
</manifest>
""",
        "$id/app/src/main/java/com/example/$id/MainActivity.java" to activity(),
    )

    private fun activity(): String {
        val body = if (this == STORE) STORE_BODY else listBody()
        return """package com.example.$id;

import android.app.Activity;
import android.os.Bundle;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        FrameLayout frame = new FrameLayout(this);
        frame.setFitsSystemWindows(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 32, 32, 32);
        frame.addView(root);
        setContentView(frame);
        TextView title = new TextView(this);
        title.setText("$title");
        title.setTextSize(24);
        root.addView(title);
$body
    }
}
"""
    }

    private fun listBody(): String {
        val number = if (this == EXPENSES) "input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);" else ""
        val total = if (this == EXPENSES) {
            "long sum = 0; for (String s : items) sum += Long.parseLong(s); title.setText(\"المجموع: \" + sum);"
        } else ""
        val valid = if (this == EXPENSES) "text.matches(\"[0-9]{1,12}\")" else "!text.isEmpty()"
        val tap = when (this) {
            TODO -> "items.set(i, items.get(i).startsWith(\"✓ \") ? items.get(i).substring(2) : \"✓ \" + items.get(i)); save.run();"
            else -> "new android.app.AlertDialog.Builder(this).setMessage(items.get(i)).show();"
        }
        return """        EditText input = new EditText(this);
        input.setHint("$hint");
        $number
        root.addView(input);
        Button add = new Button(this);
        add.setText("إضافة");
        root.addView(add);
        ListView list = new ListView(this);
        root.addView(list);
        android.content.SharedPreferences store = getPreferences(MODE_PRIVATE);
        ArrayList<String> items = new ArrayList<>();
        for (String s : store.getString("items", "").split("\u001f")) if (!s.isEmpty()) items.add(s);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, items);
        list.setAdapter(adapter);
        Runnable save = () -> {
            store.edit().putString("items", android.text.TextUtils.join("\u001f", items)).apply();
            adapter.notifyDataSetChanged();
            $total
        };
        save.run();
        add.setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if ($valid) { items.add(text); input.setText(""); save.run(); }
        });
        list.setOnItemClickListener((p, v, i, id) -> { $tap });
        list.setOnItemLongClickListener((p, v, i, id) -> { items.remove(i); save.run(); return true; });"""
    }

    fun zip(): ByteArray {
        val files = files()
        val all = files + (AppBuildGuide.FILE_NAME to AppBuildGuide.forFiles(files.keys))
        return ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                all.forEach { (name, text) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
            }
        }.toByteArray()
    }
}

private const val STORE_BODY = """        String[] names = {"منتج أول", "منتج ثانٍ", "منتج ثالث"};
        int[] prices = {10, 25, 40};
        int[] total = {0};
        StringBuilder order = new StringBuilder();
        for (int i = 0; i < names.length; i++) {
            final int n = i;
            Button item = new Button(this);
            item.setText(names[n] + " - " + prices[n]);
            item.setOnClickListener(v -> {
                total[0] += prices[n];
                order.append(names[n]).append("\n");
                title.setText("المجموع: " + total[0]);
            });
            root.addView(item);
        }
        Button send = new Button(this);
        send.setText("أرسل الطلب عبر واتساب");
        // ضع رقم المتجر بعد wa.me/ بالصيغة الدولية
        send.setOnClickListener(v -> {
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://wa.me/?text=" + android.net.Uri.encode(order.toString()))));
            } catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, "لا يوجد تطبيق لفتح الرابط", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(send);"""
