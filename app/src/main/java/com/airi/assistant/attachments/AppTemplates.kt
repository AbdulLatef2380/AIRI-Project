package com.airi.assistant.attachments

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** What the owner changes in a ready project; blank fields keep the template's own values. */
internal data class AppOptions(
    val name: String = "",
    /** Digits only, already in international form. Store only. */
    val phone: String = "",
    /** Name and price of each store product, in order. */
    val products: List<Pair<String, String>> = emptyList(),
)

/** The words go into a Java literal and an XML attribute, so nothing that could leave either stays. */
internal fun safeAppText(value: String): String =
    value.filterNot { it in "\"'\\<>&{}\$@?" || it.isISOControl() }.trim().take(APP_TEXT_LIMIT)

internal const val APP_TEXT_LIMIT = 40

/** Small dependency-free Android projects (plain Java, framework widgets) used as starting points. */
internal enum class AppTemplate(val title: String, val id: String, val hint: String) {
    TODO("قائمة مهام", "todo", "مهمة جديدة"),
    NOTES("دفتر ملاحظات", "notes", "ملاحظة جديدة"),
    EXPENSES("متتبع مصاريف", "expenses", "المبلغ"),
    STORE("متجر صغير", "store", "");

    fun files(language: String = "ar", options: AppOptions = AppOptions()): Map<String, String> = linkedMapOf(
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
  <application android:label="${safeAppText(options.name).ifEmpty { title(language) }}" android:supportsRtl="true" android:theme="@android:style/Theme.Material.Light.NoActionBar">
    <activity android:name=".MainActivity" android:exported="true">
      <intent-filter>
        <action android:name="android.intent.action.MAIN"/>
        <category android:name="android.intent.category.LAUNCHER"/>
      </intent-filter>
    </activity>
  </application>
</manifest>
""",
        "$id/app/src/main/java/com/example/$id/MainActivity.java" to activity(text(language), options),
    )

    fun title(language: String): String = if (language == "ar" || language !in TEXTS) title else when (this) {
        TODO -> listOf("To-do list", "Lista de tareas", "待办清单")
        NOTES -> listOf("Notebook", "Cuaderno de notas", "记事本")
        EXPENSES -> listOf("Expense tracker", "Control de gastos", "记账本")
        STORE -> listOf("Small shop", "Tienda pequeña", "小商店")
    }[TEXTS.keys.indexOf(language) - 1]

    private fun hint(language: String): String = if (language == "ar") hint else when (this) {
        TODO -> listOf("New task", "Nueva tarea", "新任务")
        NOTES -> listOf("New note", "Nueva nota", "新笔记")
        EXPENSES -> listOf("Amount", "Importe", "金额")
        STORE -> listOf("", "", "")
    }[TEXTS.keys.indexOf(language) - 1]

    /** The words the generated app shows. Unknown languages get the Arabic source text. */
    private fun text(language: String): ProjectText {
        val known = if (language in TEXTS) language else "ar"
        return TEXTS.getValue(known).copy(title = title(known), hint = hint(known))
    }

    private fun activity(source: ProjectText, options: AppOptions): String {
        val text = source.copy(title = safeAppText(options.name).ifEmpty { source.title })
        val body = if (this == STORE) storeBody(text, options) else listBody(text)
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
        title.setText("${text.title}");
        title.setTextSize(24);
        root.addView(title);
$body
    }
}
"""
    }

    private fun listBody(text: ProjectText): String {
        val number = if (this == EXPENSES) "input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);" else ""
        val total = if (this == EXPENSES) {
            "long sum = 0; for (String s : items) sum += Long.parseLong(s); title.setText(\"${text.total}\" + sum);"
        } else ""
        val valid = if (this == EXPENSES) "text.matches(\"[0-9]{1,12}\")" else "!text.isEmpty()"
        val tap = when (this) {
            TODO -> "items.set(i, items.get(i).startsWith(\"✓ \") ? items.get(i).substring(2) : \"✓ \" + items.get(i)); save.run();"
            else -> "new android.app.AlertDialog.Builder(this).setMessage(items.get(i)).show();"
        }
        return """        EditText input = new EditText(this);
        input.setHint("${text.hint}");
        $number
        root.addView(input);
        Button add = new Button(this);
        add.setText("${text.add}");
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

    fun zip(language: String = "ar", options: AppOptions = AppOptions()): ByteArray {
        val files = files(language, options)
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

private data class ProjectText(
    val add: String, val total: String, val products: String, val send: String,
    val phoneNote: String, val noApp: String, val title: String = "", val hint: String = "",
)

/** Arabic first: the other rows of [AppTemplate.title] follow this order. */
private val TEXTS = linkedMapOf(
    "ar" to ProjectText(
        "إضافة", "المجموع: ", "\"منتج أول\", \"منتج ثانٍ\", \"منتج ثالث\"", "أرسل الطلب عبر واتساب",
        "ضع رقم المتجر بعد wa.me/ بالصيغة الدولية", "لا يوجد تطبيق لفتح الرابط",
    ),
    "en" to ProjectText(
        "Add", "Total: ", "\"First product\", \"Second product\", \"Third product\"", "Send the order on WhatsApp",
        "Put the shop number after wa.me/ with country code", "No app can open this link",
    ),
    "es" to ProjectText(
        "Añadir", "Total: ", "\"Primer producto\", \"Segundo producto\", \"Tercer producto\"", "Enviar el pedido por WhatsApp",
        "Pon el número de la tienda tras wa.me/ con prefijo", "Ninguna app puede abrir el enlace",
    ),
    "zh" to ProjectText(
        "添加", "合计：", "\"商品一\", \"商品二\", \"商品三\"", "通过 WhatsApp 发送订单",
        "在 wa.me/ 后填写带国家区号的店铺号码", "没有可打开此链接的应用",
    ),
)

private fun storeBody(text: ProjectText, options: AppOptions): String {
    val defaults = text.products.split(", ").map { it.removeSurrounding("\"") }
    val prices = listOf("10", "25", "40")
    val names = defaults.mapIndexed { i, name ->
        "\"" + safeAppText(options.products.getOrNull(i)?.first.orEmpty()).ifEmpty { name } + "\""
    }.joinToString(", ")
    val costs = prices.mapIndexed { i, price ->
        // Parsed to a number and back, so only plain ASCII digits reach the source.
        options.products.getOrNull(i)?.second?.toIntOrNull()?.takeIf { it in 0..999999 }?.toString() ?: price
    }.joinToString(", ")
    val phone = options.phone.filter { it in '0'..'9' }
    val note = if (phone.isEmpty()) "        // ${text.phoneNote}\n" else ""
    return """        String[] names = {$names};
        int[] prices = {$costs};
        int[] total = {0};
        StringBuilder order = new StringBuilder();
        for (int i = 0; i < names.length; i++) {
            final int n = i;
            Button item = new Button(this);
            item.setText(names[n] + " - " + prices[n]);
            item.setOnClickListener(v -> {
                total[0] += prices[n];
                order.append(names[n]).append("\n");
                title.setText("${text.total}" + total[0]);
            });
            root.addView(item);
        }
        Button send = new Button(this);
        send.setText("${text.send}");
$note        send.setOnClickListener(v -> {
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://wa.me/$phone?text=" + android.net.Uri.encode(order.toString()))));
            } catch (android.content.ActivityNotFoundException e) {
                Toast.makeText(this, "${text.noApp}", Toast.LENGTH_LONG).show();
            }
        });
        root.addView(send);"""
}
