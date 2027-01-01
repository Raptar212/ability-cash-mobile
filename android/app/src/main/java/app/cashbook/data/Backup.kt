package app.cashbook.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Копия базы одним файлом: экспорт в выбранное место и восстановление из него.
 * Рабочая база всегда остаётся в `databases/` приложения.
 */
object Backup {
    /** Страховочная копия рабочей базы перед импортом — для отката. */
    const val BEFORE_IMPORT = "before-import.db"

    /**
     * Hash схем прошлых версий (`schemas/…/N.json`): такие копии тоже принимаются — Room при
     * открытии доводит их миграцией до текущей. Новая версия схемы → добавить сюда прежний hash.
     */
    val OLD_HASHES = setOf(
        "4b7a3e4e33d5dc75326ef59553f87f20", // v1
        "9eedd01f20d3d1abb1ce7f9a12214d13", // v2
        "563b7567e5c8e043aad00aad895ddec7", // v3
        "36db5c25089e903b255264853fa04ed5", // v4
        "3d91b994c54773a4ff0915d4dac5dedd", // v5
    )

    /** Hash схемы Room — копия подходит, если он совпадает с рабочей базой или есть в [OLD_HASHES]. */
    fun identityHash(db: AppDatabase): String =
        db.query("SELECT identity_hash FROM room_master_table LIMIT 1", null).use { c ->
            check(c.moveToFirst()) { "Нет room_master_table" }
            c.getString(0)
        }

    /**
     * Записать полную базу: сначала WAL сбрасывается в основной файл, и только потом
     * открывается [open] — выбранный файл не затирается, если база занята.
     */
    fun export(context: Context, db: AppDatabase, open: () -> OutputStream) {
        checkpoint(db)
        open().use { out -> context.getDatabasePath(AppDatabase.NAME).inputStream().use { it.copyTo(out) } }
    }

    /**
     * Копия базы [name] для «Поделиться» — одна в `cache/share` (папка из `res/xml/share_paths.xml`): прошлая
     * удаляется, а [name] каждый раз новое: прежний получатель по своей ссылке новую копию не прочтёт.
     * Сразу после отправки удалять нельзя — почта и мессенджеры дочитывают файл позже.
     */
    @Synchronized // не посреди restore(): там файл базы подменяется
    fun shareCopy(context: Context, name: String): File {
        val dir = File(context.cacheDir, "share")
        dir.deleteRecursively()
        check(dir.mkdirs()) { "Не создать папку для копии" }
        val file = File(dir, name)
        try {
            export(context, AppDatabase.get(context)) { file.outputStream() }
        } catch (e: Exception) {
            file.delete() // недописанную копию не отправить
            throw e
        }
        return file
    }

    /** Сбросить WAL в основной файл: дальше его можно копировать как целую базу. */
    private fun checkpoint(db: AppDatabase) = db.query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { c ->
        check(c.moveToFirst() && c.getInt(0) == 0) { "База занята, повторите ещё раз" }
    }

    private fun staged(context: Context) = File(context.getDatabasePath(AppDatabase.NAME).path + ".import")
    private fun older(context: Context) = File(context.filesDir, "$BEFORE_IMPORT.old")

    /** Копия [from] в [to] одним шагом: сначала целиком на диск рядом, потом `move`. */
    private fun copyAtomic(from: File, to: File) {
        val tmp = File(to.path + ".tmp")
        try {
            from.inputStream().use { input ->
                tmp.outputStream().use { out ->
                    input.copyTo(out)
                    out.fd.sync()
                }
            }
            move(tmp, to)
        } finally {
            tmp.delete()
        }
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /**
     * Довести до порядка оборванную замену (исключение, убитый процесс): новая база не встала на место —
     * [previous] снова прежний, иначе возврат потерял бы данные, которые возвращали. Без обрыва ничего не делает.
     */
    @Synchronized
    fun recover(context: Context) {
        val old = older(context)
        if (old.exists()) {
            if (staged(context).exists()) move(old, File(context.filesDir, BEFORE_IMPORT)) else old.delete()
        }
        staged(context).delete()
        for (name in listOf(BEFORE_IMPORT, older(context).name)) File(context.filesDir, "$name.tmp").delete() // недописанные copyAtomic
    }

    /** Данные, которые были до последней замены ([restore]); null — замен не было. Время файла — время замены. */
    fun previous(context: Context): File? = File(context.filesDir, BEFORE_IMPORT).takeIf { it.isFile }

    /** Убрать файл импорта и служебные файлы SQLite, созданные проверкой [check]. */
    fun discard(file: File) {
        for (f in listOf(file, File(file.path + "-wal"), File(file.path + "-shm"))) f.delete()
    }

    /** Скопировать выбранный файл во временный [dest] (проверка и замена идут по нему). */
    fun receive(input: InputStream, dest: File) {
        discard(dest) // без старых -wal/-shm от прошлой проверки
        dest.outputStream().use { input.copyTo(it) }
    }

    /** Ошибка для показа, если [file] — не копия базы этого приложения; null — годится. */
    fun check(file: File, expectedHash: String): String? {
        if (file.length() == 0L) return "Файл пустой"
        return try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val ok = db.rawQuery("PRAGMA quick_check", null).use { it.moveToFirst() && it.getString(0) == "ok" }
                if (!ok) return "Файл повреждён"
                val hash = try {
                    db.rawQuery("SELECT identity_hash FROM room_master_table LIMIT 1", null)
                        .use { if (it.moveToFirst()) it.getString(0) else null }
                } catch (e: SQLiteException) {
                    null
                }
                when (hash) {
                    null -> "Это не копия базы Cashbook"
                    expectedHash, in OLD_HASHES -> null
                    else -> "Копия от другой версии приложения"
                }
            }
        } catch (e: SQLiteException) {
            "Это не копия базы Cashbook"
        }
    }

    /**
     * Заменить рабочую базу проверенным [file]. Текущая база закрывается и сохраняется в
     * `files/before-import.db`. После вызова базу открывают заново через [AppDatabase.get].
     *
     * Замена атомарная: копия пишется во временный файл рядом с базой и встаёт на место одним
     * `move` последним шагом. Сбой на любом шаге до него — рабочая база не изменена.
     *
     * Только по одному (`@Synchronized`): пересоздание экрана во время восстановления не
     * запустит второе параллельно. Возвращает false, если файла импорта нет — нечего делать
     * (например, восстановление уже прошло).
     */
    @Synchronized
    fun restore(context: Context, file: File): Boolean = restore(context, file, ::move)

    /** [replace] — последний шаг, подмена файла базы; отдельно — чтобы тест проверил его сбой. */
    @Synchronized
    internal fun restore(context: Context, file: File, replace: (File, File) -> Unit): Boolean {
        if (!file.exists()) return false
        recover(context)
        val dbFile = context.getDatabasePath(AppDatabase.NAME)
        val staged = staged(context)
        val safety = File(context.filesDir, BEFORE_IMPORT)
        try {
            file.inputStream().use { input ->
                staged.outputStream().use { out ->
                    input.copyTo(out)
                    out.fd.sync() // на диске до замены
                }
            }
            checkpoint(AppDatabase.get(context)) // иначе последние операции могли бы не попасть в страховку
            AppDatabase.reset()
            if (dbFile.exists()) {
                // Прежняя страховка — до самого конца: при возврате восстанавливают именно её.
                if (safety.exists()) {
                    val replaced = safety.lastModified()
                    copyAtomic(safety, older(context))
                    older(context).setLastModified(replaced)
                }
                copyAtomic(dbFile, safety)
            }
            // Пусто после закрытия; удаляем, чтобы чужой WAL не лёг поверх новой базы.
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
            replace(staged, dbFile)
        } finally {
            recover(context) // замена прошла — убрать лишнее; сбой — вернуть прежнюю страховку
        }
        discard(file)
        return true
    }
}
