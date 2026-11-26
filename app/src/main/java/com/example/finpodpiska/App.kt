package com.example.finpodpiska

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.room.*
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// ===== ENUMS =====

enum class Category(val emoji: String, val displayName: String, val color: Int) {
    VIDEO("🎬", "Видео", 0xFFE53935.toInt()),
    MUSIC("🎵", "Музыка", 0xFF8E24AA.toInt()),
    GAMES("🎮", "Игры", 0xFF43A047.toInt()),
    SOFTWARE("💻", "Софт", 0xFF1E88E5.toInt()),
    EDUCATION("📚", "Образование", 0xFFFB8C00.toInt()),
    NEWS("📰", "Новости", 0xFF6D4C41.toInt()),
    CLOUD("☁️", "Облако", 0xFF00ACC1.toInt()),
    FITNESS("💪", "Спорт", 0xFFD81B60.toInt()),
    SHOPPING("🛍️", "Покупки", 0xFF5E35B1.toInt()),
    FOOD("🍔", "Еда", 0xFF43A047.toInt()),
    TRANSPORT("🚗", "Транспорт", 0xFF039BE5.toInt()),
    OTHER("📦", "Другое", 0xFF757575.toInt());
    
    companion object {
        fun fromName(n: String) = values().firstOrNull { it.name == n } ?: OTHER
        fun detect(text: String): Category {
            val t = text.lowercase()
            return when {
                listOf("youtube","netflix","кинопоиск","ivi","okko","wink","start","hbo","disney").any { t.contains(it) } -> VIDEO
                listOf("spotify","яндекс музыка","apple music","zvuk","deezer","tidal").any { t.contains(it) } -> MUSIC
                listOf("game pass","playstation","steam","xbox","ea play","ubisoft").any { t.contains(it) } -> GAMES
                listOf("adobe","office","figma","notion","dropbox","icloud","google one").any { t.contains(it) } -> SOFTWARE
                listOf("coursera","udemy","skillbox","skyeng","duolingo").any { t.contains(it) } -> EDUCATION
                listOf("ведомости","коммерсантъ","forbes","rbk").any { t.contains(it) } -> NEWS
                listOf("яндекс еда","delivery club","самокат").any { t.contains(it) } -> FOOD
                listOf("яндекс такси","uber","ситимобил").any { t.contains(it) } -> TRANSPORT
                else -> OTHER
            }
        }
    }
}

enum class Currency(val symbol: String, val code: String) {
    RUB("₽", "RUB"), USD("$", "USD"), EUR("€", "EUR"), CNY("¥", "CNY");
    companion object { fun fromCode(c: String) = values().firstOrNull { it.code == c } ?: RUB }
}

enum class Period(val displayName: String, val months: Double, val days: Int) {
    WEEK("Неделя", 0.23, 7),
    MONTH("Месяц", 1.0, 30),
    QUARTER("Квартал", 3.0, 90),
    HALF_YEAR("Полгода", 6.0, 180),
    YEAR("Год", 12.0, 365)
}

// ===== MODELS =====

@Entity(tableName = "subscriptions")
data class Sub(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val amount: Double,
    val currency: String = "RUB",
    val period: String = "MONTH",
    val card: String = "",
    val cardName: String = "",
    val startDate: Long,
    val renewal: Long,
    val category: String = "OTHER",
    val autoRenew: Boolean = true,
    val url: String = "",
    val login: String = "",
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    fun monthlyCost(): Double = amount / Period.valueOf(period).months
    fun yearlyCost(): Double = monthlyCost() * 12.0
    fun daysLeft(): Long = (renewal - System.currentTimeMillis()) / 86400000L
    fun daysUsed(): Long = (System.currentTimeMillis() - startDate) / 86400000L
    fun totalDays(): Int = Period.valueOf(period).days
    fun progressPercent(): Int {
        val used = daysUsed()
        val total = totalDays()
        return ((used.toFloat() / total) * 100).toInt().coerceIn(0, 100)
    }
    fun cat(): Category = Category.fromName(category)
    fun cur(): Currency = Currency.fromCode(currency)
    fun per(): Period = Period.valueOf(period)
}

// ===== DAO =====

@Dao
interface SubDao {
    @Insert suspend fun insert(s: Sub)
    @Update suspend fun update(s: Sub)
    @Delete suspend fun delete(s: Sub)
    @Query("SELECT * FROM subscriptions ORDER BY renewal ASC") fun all(): LiveData<List<Sub>>
    @Query("SELECT SUM(amount / CASE period WHEN 'WEEK' THEN 0.23 WHEN 'MONTH' THEN 1.0 WHEN 'QUARTER' THEN 3.0 WHEN 'HALF_YEAR' THEN 6.0 WHEN 'YEAR' THEN 12.0 END) FROM subscriptions") fun totalMonthly(): LiveData<Double?>
    @Query("SELECT SUM(amount / CASE period WHEN 'WEEK' THEN 0.23 WHEN 'MONTH' THEN 1.0 WHEN 'QUARTER' THEN 3.0 WHEN 'HALF_YEAR' THEN 6.0 WHEN 'YEAR' THEN 12.0 END) * 12 FROM subscriptions") fun totalYearly(): LiveData<Double?>
    @Query("SELECT COUNT(*) FROM subscriptions") fun count(): LiveData<Int>
    @Query("SELECT * FROM subscriptions WHERE renewal BETWEEN :from AND :to ORDER BY renewal") fun urgent(from: Long, to: Long): LiveData<List<Sub>>
    @Query("SELECT category, COUNT(*) as count FROM subscriptions GROUP BY category") fun byCategory(): LiveData<List<CategoryCount>>
    data class CategoryCount(val category: String, val count: Int)
}

// ===== DATABASE =====

@Database(entities = [Sub::class], version = 1, exportSchema = false)
abstract class DB : RoomDatabase() {
    abstract fun subDao(): SubDao
    companion object {
        @Volatile private var I: DB? = null
        fun get(c: Context) = I ?: synchronized(this) {
            Room.databaseBuilder(c, DB::class.java, "fin_db").build().also { I = it }
        }
    }
}

// ===== OCR =====

object OcrHelper {
    private val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    
    suspend fun scan(ctx: Context, uri: Uri): String = suspendCancellableCoroutine { cont ->
        try {
            val image = InputImage.fromFilePath(ctx, uri)
            rec.process(image)
                .addOnSuccessListener { result -> if (cont.isActive) cont.resume(result.text) }
                .addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
        } catch (e: Exception) { if (cont.isActive) cont.resumeWithException(e) }
    }

    data class Parsed(val name: String, val amount: Double?, val card: String?, val date: Long?, val category: String, val currency: String, val period: String)

    fun parse(text: String): Parsed {
        val lower = text.lowercase()
        val amount = Regex("""(\d+[.,]?\d*)\s*(?:₽|руб|RUB)""").find(text)?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull()
            ?: Regex("""\$\s*(\d+[.,]?\d*)""").find(text)?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull()
        val card = Regex("""\*{0,4}(\d{4})""").find(text)?.groupValues?.get(1)
        val date = Regex("""(\d{2})[./-](\d{2})[./-](\d{4})""").find(text)?.let {
            Calendar.getInstance().apply { set(it.groupValues[3].toInt(), it.groupValues[2].toInt() - 1, it.groupValues[1].toInt()) }.timeInMillis
        }
        val currency = when {
            Regex("""\$\s*\d|usd""").containsMatchIn(lower) -> "USD"
            Regex("""€\s*\d|eur""").containsMatchIn(lower) -> "EUR"
            else -> "RUB"
        }
        val period = when {
            Regex("""год|year|12\s*мес""").containsMatchIn(lower) -> "YEAR"
            Regex("""квартал|quarter""").containsMatchIn(lower) -> "QUARTER"
            Regex("""недел|week""").containsMatchIn(lower) -> "WEEK"
            else -> "MONTH"
        }
        val cat = Category.detect(text)
        val name = listOf("Netflix", "Spotify", "YouTube Premium", "Яндекс Музыка", "Кинопоиск", "Figma", "Adobe Creative Cloud", "Microsoft 365", "Xbox Game Pass", "iCloud+", "Google One", "Яндекс Плюс")
            .firstOrNull { text.lowercase().contains(it.lowercase()) } ?: "${cat.emoji} ${cat.displayName}"
        return Parsed(name, amount, card, date, cat.name, currency, period)
    }
}

// ===== MAIN ACTIVITY =====

class MainActivity : AppCompatActivity() {
    private val db by lazy { DB.get(this) }
    private val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    private val sdfShort = SimpleDateFormat("dd.MM", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        val root = ScrollView(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setBackgroundColor(0xFFF8F9FA.toInt())
        }

        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // Заголовок
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF1976D2.toInt())
            setPadding(48, 64, 48, 48)
        }
        val title = TextView(this).apply {
            text = "🔔 Мои подписки"
            textSize = 28f
            setTextColor(0xFFFFFFFF.toInt())
            typeface = Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "Управляй подписками и не забывай продлевать"
            textSize = 14f
            setTextColor(0xFFBBDEFB.toInt())
            setPadding(0, 8, 0, 0)
        }
        header.addView(title)
        header.addView(subtitle)
        mainLayout.addView(header)

        // Сводная статистика
        val statsCard = createStatsCard(this)
        mainLayout.addView(statsCard)

        // Кнопки действий
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(32, 32, 32, 16)
        }
        val btnAdd = createButton(this, "➕ Добавить", 0xFF1976D2.toInt()) { showSubDialog(null) }
        val btnScan = createButton(this, "📷 Сканировать", 0xFF43A047.toInt()) { pickImage.launch("image/*") }
        btnRow.addView(btnAdd)
        btnRow.addView(btnScan)
        mainLayout.addView(btnRow)

        // Срочные подписки
        val urgentLabel = TextView(this).apply {
            text = "⚠️ Требуют внимания"
            textSize = 18f
            setPadding(48, 24, 48, 16)
            typeface = Typeface.DEFAULT_BOLD
        }
        mainLayout.addView(urgentLabel)

        val urgentRecycler = RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            layoutManager = LinearLayoutManager(this@MainActivity)
            isNestedScrollingEnabled = false
        }
        mainLayout.addView(urgentRecycler)

        // Все подписки
        val allLabel = TextView(this).apply {
            text = "📋 Все подписки"
            textSize = 18f
            setPadding(48, 32, 48, 16)
            typeface = Typeface.DEFAULT_BOLD
        }
        mainLayout.addView(allLabel)

        val allRecycler = RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            layoutManager = LinearLayoutManager(this@MainActivity)
            isNestedScrollingEnabled = false
        }
        mainLayout.addView(allRecycler)

        root.addView(mainLayout)
        setContentView(root)

        // Инициализация
        createNotificationChannel()

        // Данные
        val tvTotal = statsCard.findViewById<TextView>(R.id.tv_total)
        val tvYearly = statsCard.findViewById<TextView>(R.id.tv_yearly)
        val tvCount = statsCard.findViewById<TextView>(R.id.tv_count)
        val tvUrgent = statsCard.findViewById<TextView>(R.id.tv_urgent)

        db.subDao().totalMonthly().observe(this) { total -> tvTotal.text = "${"%.0f".format(total ?: 0.0)} ₽/мес" }
        db.subDao().totalYearly().observe(this) { total -> tvYearly.text = "${"%.0f".format(total ?: 0.0)} ₽/год" }
        db.subDao().count().observe(this) { count -> tvCount.text = "$count подписок" }

        // Срочные (менее 7 дней)
        val urgentAdapter = SubCardAdapter(
            onEdit = { sub: Sub -> showSubDialog(sub) },
            onDelete = { sub: Sub -> deleteSub(sub) },
            onRenew = { sub: Sub -> renewSub(sub) }
        )
        urgentRecycler.adapter = urgentAdapter
        
        val now = System.currentTimeMillis()
        val week = now + 7L * 86400000L
        db.subDao().urgent(now, week).observe(this) { list ->
            urgentAdapter.submitList(list)
            tvUrgent.text = "${list.size} требуют внимания"
        }

        // Все подписки
        val allAdapter = SubCardAdapter(
            onEdit = { sub: Sub -> showSubDialog(sub) },
            onDelete = { sub: Sub -> deleteSub(sub) },
            onRenew = { sub: Sub -> renewSub(sub) }
        )
        allRecycler.adapter = allAdapter
        db.subDao().all().observe(this) { list -> 
            allAdapter.submitList(list)
            // Планируем уведомления
            list.forEach { scheduleReminders(it) }
        }
    }

    private fun createStatsCard(context: Context): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFFFFFFF.toInt())
            setPadding(48, 48, 48, 48)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(32, 0, 32, 32)
            }
            elevation = 8f
        }

        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val tvTotal = TextView(context).apply {
            id = R.id.tv_total
            text = "0 ₽/мес"
            textSize = 24f
            setTextColor(0xFF1976D2.toInt())
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvYearly = TextView(context).apply {
            id = R.id.tv_yearly
            text = "0 ₽/год"
            textSize = 16f
            setTextColor(0xFF757575.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvCount = TextView(context).apply {
            id = R.id.tv_count
            text = "0 подписок"
            textSize = 14f
            setTextColor(0xFF757575.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvUrgent = TextView(context).apply {
            id = R.id.tv_urgent
            text = "0 требуют внимания"
            textSize = 14f
            setTextColor(0xFFE53935.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        grid.addView(tvTotal)
        grid.addView(tvYearly)
        card.addView(grid)

        val grid2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 24, 0, 0)
        }
        grid2.addView(tvCount)
        grid2.addView(tvUrgent)
        card.addView(grid2)

        return card
    }

    private fun createButton(context: Context, text: String, color: Int, onClick: () -> Unit): Button {
        return Button(context).apply {
            this.text = text
            setBackgroundColor(color)
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(0, 0, 16, 0)
            }
            setPadding(32, 24, 32, 24)
            setOnClickListener { onClick() }
        }
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let { processImage(it) }
    }

    private fun processImage(uri: Uri) {
        lifecycleScope.launch {
            try {
                val text = withContext(Dispatchers.IO) { OcrHelper.scan(this@MainActivity, uri) }
                val r = OcrHelper.parse(text)
                showSubDialog(null, r)
                Toast.makeText(this@MainActivity, "✅ Распознано: ${r.name}", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "❌ Ошибка: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showSubDialog(existing: Sub?, parsed: OcrHelper.Parsed? = null) {
        val context = this
        val scroll = ScrollView(context)
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 32, 48, 32)
        }

        // Название
        val etName = createEditText(context, "Название сервиса *", existing?.name ?: parsed?.name ?: "")
        layout.addView(etName)

        // Описание
        val etDescription = createEditText(context, "Описание / комментарий", existing?.description ?: "")
        etDescription.minLines = 2
        layout.addView(etDescription)

        // Цена и валюта
        val priceRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val etAmount = createEditText(context, "Цена *", existing?.amount?.toString() ?: parsed?.amount?.toString() ?: "")
        etAmount.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f).apply { setMargins(0, 0, 16, 0) }
        val spinnerCurr = createSpinner(context, Currency.values().map { "${it.symbol} ${it.code}" })
        val curIdx = Currency.values().indexOf(Currency.fromCode(existing?.currency ?: parsed?.currency ?: "RUB"))
        spinnerCurr.setSelection(if (curIdx >= 0) curIdx else 0)
        spinnerCurr.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        priceRow.addView(etAmount)
        priceRow.addView(spinnerCurr)
        layout.addView(priceRow)

        // Период и категория
        val periodRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val spinnerPeriod = createSpinner(context, Period.values().map { it.displayName })
        val perIdx = Period.values().indexOf(Period.valueOf(existing?.period ?: parsed?.period ?: "MONTH"))
        spinnerPeriod.setSelection(if (perIdx >= 0) perIdx else 1)
        spinnerPeriod.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, 16, 0) }
        val spinnerCat = createSpinner(context, Category.values().map { "${it.emoji} ${it.displayName}" })
        val catIdx = Category.values().indexOf(Category.fromName(existing?.category ?: parsed?.category ?: "OTHER"))
        spinnerCat.setSelection(if (catIdx >= 0) catIdx else 0)
        spinnerCat.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        periodRow.addView(spinnerPeriod)
        periodRow.addView(spinnerCat)
        layout.addView(periodRow)

        // Даты
        val defaultRenewal = existing?.renewal ?: parsed?.date ?: (System.currentTimeMillis() + 30L * 86400000)
        val defaultStart = existing?.startDate ?: (defaultRenewal - 30L * 86400000)
        val etStartDate = createEditText(context, "Дата начала", sdf.format(Date(defaultStart)))
        layout.addView(etStartDate)
        val etRenewalDate = createEditText(context, "Дата окончания *", sdf.format(Date(defaultRenewal)))
        layout.addView(etRenewalDate)

        // Карта
        val etCard = createEditText(context, "Номер карты (последние 4 цифры)", existing?.card ?: parsed?.card ?: "")
        layout.addView(etCard)
        val etCardName = createEditText(context, "Название карты (напр. Сбербанк, Тинькофф)", existing?.cardName ?: "")
        layout.addView(etCardName)

        // URL и логин
        val etUrl = createEditText(context, "URL для управления подпиской", existing?.url ?: "")
        layout.addView(etUrl)
        val etLogin = createEditText(context, "Логин / email", existing?.login ?: "")
        layout.addView(etLogin)

        // Заметки
        val etNotes = createEditText(context, "Заметки", existing?.notes ?: "")
        etNotes.minLines = 3
        layout.addView(etNotes)

        // Автопродление
        val switchAutoRenew = Switch(context).apply {
            text = "Напоминать об окончании"
            isChecked = existing?.autoRenew ?: true
            setPadding(0, 32, 0, 0)
        }
        layout.addView(switchAutoRenew)

        scroll.addView(layout)

        AlertDialog.Builder(context)
            .setTitle(if (existing == null) "➕ Новая подписка" else "✏️ Редактировать")
            .setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                val name = etName.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(context, "Введите название", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val amount = etAmount.text.toString().toDoubleOrNull()
                if (amount == null) {
                    Toast.makeText(context, "Введите цену", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val renewalDate = parseDate(etRenewalDate.text.toString())
                if (renewalDate == null) {
                    Toast.makeText(context, "Введите дату окончания", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                val currency = Currency.values()[spinnerCurr.selectedItemPosition].code
                val period = Period.values()[spinnerPeriod.selectedItemPosition].name
                val category = Category.values()[spinnerCat.selectedItemPosition].name
                val startDate = parseDate(etStartDate.text.toString()) ?: (renewalDate - 30L * 86400000)

                val sub = Sub(
                    existing?.id ?: 0,
                    name,
                    etDescription.text.toString(),
                    amount,
                    currency,
                    period,
                    etCard.text.toString(),
                    etCardName.text.toString(),
                    startDate,
                    renewalDate,
                    category,
                    switchAutoRenew.isChecked,
                    etUrl.text.toString(),
                    etLogin.text.toString(),
                    etNotes.text.toString()
                )

                lifecycleScope.launch(Dispatchers.IO) {
                    if (existing == null) {
                        db.subDao().insert(sub)
                        if (switchAutoRenew.isChecked) scheduleReminders(sub)
                    } else {
                        db.subDao().update(sub)
                        if (switchAutoRenew.isChecked) scheduleReminders(sub) else cancelReminders(sub.id)
                    }
                }
                Toast.makeText(context, "✅ Сохранено", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun createEditText(context: Context, hint: String, value: String = ""): EditText {
        return EditText(context).apply {
            this.hint = hint
            setText(value)
            setPadding(24, 24, 24, 24)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = 16
            }
            setBackgroundColor(0xFFF5F5F5.toInt())
        }
    }

    private fun createSpinner(context: Context, items: List<String>): Spinner {
        return Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, items)
            setPadding(24, 24, 24, 24)
            setBackgroundColor(0xFFF5F5F5.toInt())
        }
    }

    private fun deleteSub(sub: Sub) {
        AlertDialog.Builder(this)
            .setTitle("Удалить подписку?")
            .setMessage("«${sub.name}» будет удалена навсегда")
            .setPositiveButton("Удалить") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) { 
                    db.subDao().delete(sub)
                    cancelReminders(sub.id)
                }
                Toast.makeText(this, "Удалено", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun renewSub(sub: Sub) {
        val calendar = Calendar.getInstance()
        calendar.timeInMillis = sub.renewal
        when (sub.period) {
            "WEEK" -> calendar.add(Calendar.WEEK_OF_YEAR, 1)
            "MONTH" -> calendar.add(Calendar.MONTH, 1)
            "QUARTER" -> calendar.add(Calendar.MONTH, 3)
            "HALF_YEAR" -> calendar.add(Calendar.MONTH, 6)
            "YEAR" -> calendar.add(Calendar.YEAR, 1)
        }
        val newRenewal = calendar.timeInMillis
        val newStart = sub.renewal
        
        val updated = sub.copy(renewal = newRenewal, startDate = newStart)
        lifecycleScope.launch(Dispatchers.IO) {
            db.subDao().update(updated)
            if (sub.autoRenew) scheduleReminders(updated)
        }
        Toast.makeText(this, "✅ ${sub.name} продлена до ${sdf.format(Date(newRenewal))}", Toast.LENGTH_LONG).show()
    }

    private fun parseDate(s: String): Long? {
        val p = s.split(".")
        if (p.size != 3) return null
        val d = p[0].toIntOrNull() ?: return null
        val m = p[1].toIntOrNull() ?: return null
        val y = p[2].toIntOrNull() ?: return null
        return Calendar.getInstance().apply { set(y, m - 1, d, 0, 0, 0) }.timeInMillis
    }

    // ===== УВЕДОМЛЕНИЯ =====

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "subscription_reminders",
                "Напоминания о подписках",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Уведомления об окончании подписок"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun scheduleReminders(sub: Sub) {
        if (!sub.autoRenew) return
        
        val alarm = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        
        // Напоминания за 14, 7, 3, 1 день
        listOf(14L, 7L, 3L, 1L).forEach { daysBefore ->
            val intent = Intent(this, ReminderReceiver::class.java).apply {
                putExtra("sub_id", sub.id)
                putExtra("sub_name", sub.name)
                putExtra("days_before", daysBefore)
                putExtra("amount", sub.amount)
                putExtra("currency", sub.currency)
            }
            val requestCode = (sub.id * 1000 + daysBefore).toInt()
            val pending = PendingIntent.getBroadcast(
                this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerTime = sub.renewal - daysBefore * 86400000L
            if (triggerTime > System.currentTimeMillis()) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerTime, pending)
            }
        }
    }

    private fun cancelReminders(subId: Long) {
        val alarm = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        listOf(1L, 3L, 7L, 14L).forEach { daysBefore ->
            val intent = Intent(this, ReminderReceiver::class.java)
            val requestCode = (subId * 1000 + daysBefore).toInt()
            val pending = PendingIntent.getBroadcast(
                this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarm.cancel(pending)
        }
    }

    class ReminderReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val subName = intent.getStringExtra("sub_name") ?: return
            val daysBefore = intent.getLongExtra("days_before", 0)
            val amount = intent.getDoubleExtra("amount", 0.0)
            val currency = intent.getStringExtra("currency") ?: "RUB"
            val curSymbol = Currency.fromCode(currency).symbol
            
            val title = when (daysBefore) {
                1L -> "⚠️ Завтра заканчивается!"
                3L -> "🔔 Через 3 дня"
                7L -> "📅 Через неделю"
                14L -> "📆 Через 2 недели"
                else -> "Напоминание"
            }
            
            val message = "«$subName» — $amount$curSymbol. Продлить или отключить?"
            
            val notification = NotificationCompat.Builder(ctx, "subscription_reminders")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText("Подписка «$subName» стоимостью $amount$curSymbol заканчивается через $daysBefore дн. Проверьте, нужно ли продлить или отключить."))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .build()
            
            ctx.getSystemService(NotificationManager::class.java)
                .notify(subName.hashCode() + daysBefore.toInt(), notification)
        }
    }

    // ===== АДАПТЕР КАРТОЧЕК =====

    class SubCardAdapter(
        private val onEdit: ((Sub) -> Unit)?,
        private val onDelete: ((Sub) -> Unit)?,
        private val onRenew: ((Sub) -> Unit)?
    ) : ListAdapter<Sub, SubCardAdapter.VH>(object : DiffUtil.ItemCallback<Sub>() {
        override fun areItemsTheSame(a: Sub, b: Sub) = a.id == b.id
        override fun areContentsTheSame(a: Sub, b: Sub) = a == b
    }) {
        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val layoutCard: LinearLayout = view.findViewById(R.id.layout_card)
            val tvEmoji: TextView = view.findViewById(R.id.tv_emoji)
            val tvName: TextView = view.findViewById(R.id.tv_name)
            val tvAmount: TextView = view.findViewById(R.id.tv_amount)
            val tvProgress: TextView = view.findViewById(R.id.tv_progress)
            val tvDetails: TextView = view.findViewById(R.id.tv_details)
            val tvCard: TextView = view.findViewById(R.id.tv_card)
            val tvDaysLeft: TextView = view.findViewById(R.id.tv_days_left)
            val progressBar: ProgressBar = view.findViewById(R.id.progress_bar)
            val btnRenew: Button = view.findViewById(R.id.btn_renew)
            val btnEdit: Button = view.findViewById(R.id.btn_edit)
            val btnDelete: Button = view.findViewById(R.id.btn_delete)
        }
        
        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            val view = LayoutInflater.from(p.context).inflate(R.layout.item_sub_card, p, false)
            return VH(view)
        }
        
        override fun onBindViewHolder(h: VH, pos: Int) {
            val s = getItem(pos)
            val days = s.daysLeft()
            val progress = s.progressPercent()
            
            h.tvEmoji.text = s.cat().emoji
            h.tvName.text = s.name
            h.tvAmount.text = "${"%.0f".format(s.amount)} ${s.cur().symbol}/${s.per().displayName}"
            h.tvProgress.text = "$progress% использовано • $days дн. осталось"
            h.tvDetails.text = "${sdf.format(Date(s.startDate))} — ${sdf.format(Date(s.renewal))}"
            h.tvCard.text = if (s.cardName.isNotEmpty()) "💳 ${s.cardName} *${s.card.takeLast(4)}" else if (s.card.isNotEmpty()) "💳 *${s.card.takeLast(4)}" else ""
            h.tvDaysLeft.text = when {
                days < 0 -> "⚠️ Просрочено"
                days == 0L -> "🔴 Сегодня!"
                days == 1L -> "🟠 Завтра"
                days <= 3 -> "🟡 $days дн."
                days <= 7 -> "🟢 $days дн."
                else -> "⚪ $days дн."
            }
            
            h.progressBar.progress = progress
            
            // Цвет карточки
            val bgColor = when {
                days <= 1 -> 0xFFFFEBEE.toInt()
                days <= 3 -> 0xFFFFF3E0.toInt()
                days <= 7 -> 0xFFFFF9C4.toInt()
                else -> 0xFFFFFFFF.toInt()
            }
            h.layoutCard.setBackgroundColor(bgColor)
            
            h.btnRenew.setOnClickListener { onRenew?.invoke(s) }
            h.btnEdit.setOnClickListener { onEdit?.invoke(s) }
            h.btnDelete.setOnClickListener { onDelete?.invoke(s) }
        }
    }
}
