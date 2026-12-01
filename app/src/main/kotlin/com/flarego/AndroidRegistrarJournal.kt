package com.flarego

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteConstraintException
import com.flarego.core.model.*
import com.flarego.core.ports.RegistrarJournal

/** No credentials or request bodies. Account-level uniqueness also covers reconnecting a different local Token. */
internal class AndroidRegistrarJournal(context: Context, demo: Boolean) :
    SQLiteOpenHelper(context, if (demo) "demo-registrar.db" else "registrar.db", null, 1), RegistrarJournal {
    override fun onCreate(db: SQLiteDatabase) = db.execSQL(
        "CREATE TABLE orders (account TEXT NOT NULL, domain TEXT NOT NULL, stage TEXT NOT NULL, PRIMARY KEY(account,domain))")
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int): Unit = error("不支持的注册记录版本")
    override fun orders(account: AccountScope): Map<String, RegistrarStage> =
        readableDatabase.query("orders", arrayOf("domain", "stage"), "account=?", arrayOf(account.accountId), null, null, null)
            .use { rows -> buildMap { while (rows.moveToNext()) put(rows.getString(0), RegistrarStage.valueOf(rows.getString(1))) } }
    override fun reserve(account: AccountScope, name: String): Boolean {
        val values = ContentValues().apply { put("account", account.accountId); put("domain", name); put("stage", RegistrarStage.UNKNOWN.name) }
        return try { writableDatabase.insertOrThrow("orders", null, values); true }
        catch (_: SQLiteConstraintException) { false }
    }
    override fun reserveToSend(account: AccountScope, name: String, validate: () -> Unit): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (!reserve(account, name)) return false
            validate() // Includes time spent waiting for SQLite. Failure rolls back this insert.
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        // Committing the durable marker may itself block. Only its creator, synchronously before
        // the transport has started, can release it. A crash after commit never grants a retry.
        try { validate() } catch (e: Exception) {
            db.delete("orders", "account=? AND domain=? AND stage='UNKNOWN'", arrayOf(account.accountId, name))
            throw e
        }
        return true
    }
    override fun record(account: AccountScope, name: String, stage: RegistrarStage) {
        // A late POST/GET from a second activity must never regress an observed terminal workflow.
        val changed = writableDatabase.update("orders", ContentValues().apply { put("stage", stage.name) },
            "account=? AND domain=? AND stage NOT IN ('SUCCEEDED','FAILED')", arrayOf(account.accountId, name))
        check(changed == 1 || orders(account)[name] in setOf(RegistrarStage.SUCCEEDED, RegistrarStage.FAILED))
    }
}
