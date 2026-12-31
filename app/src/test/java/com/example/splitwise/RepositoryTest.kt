package com.example.splitwise

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.splitwise.data.*
import com.example.splitwise.domain.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RepositoryTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val dbs = mutableListOf<AppDb>()

    private fun phone(): Pair<Repository, AppDao> {
        val db = Room.inMemoryDatabaseBuilder(ctx, AppDb::class.java).build().also { dbs += it }
        return Repository(db, Settings(ctx)) to db.dao()
    }
    @After fun close() = dbs.forEach { it.close() }

    private val today = LocalDate.of(2027, 3, 10).toEpochDay()
    private val rent = RecurringEntity(
        "r1", "g1", "Rent", 1000, "USD", baseAmount = 1000, paidById = "m1", sharesJson = Json.encodeLongMap(mapOf("m1" to 1000L)),
        interval = "MONTHLY", nextDue = today, anchorDay = 10, updatedAt = 5,
    )
    private suspend fun AppDao.seed() {
        upsertGroup(GroupEntity("g1", "Flat", "USD", updatedAt = 1))
        upsertMember(MemberEntity("m1", "g1", "Asha", isMe = true, updatedAt = 1))
        upsertRecurring(rent)
    }

    @Test fun recurringNeverReplacesAnEditedOrDeletedExpense() = runBlocking {
        val (repo, dao) = phone(); dao.seed()
        val e = repo.generateDue(today).single()
        repo.deleteExpense(e)
        dao.upsertRecurring(rent) // an import can bring back an older due date
        assertTrue(repo.generateDue(today).isEmpty())
        assertTrue(dao.rawExpenses().single().deleted)
        assertEquals(5L, dao.rawRecurring().single().updatedAt)
        assertEquals(LocalDate.of(2027, 4, 10).toEpochDay(), dao.rawRecurring().single().nextDue)
    }

    @Test fun editsWinOverAnotherPhonesLaterGeneratedCopy() = runBlocking {
        val now = LocalDate.now().toEpochDay()
        val (a, daoA) = phone(); daoA.seed(); daoA.upsertRecurring(rent.copy(nextDue = now))
        val (b, daoB) = phone(); daoB.seed(); daoB.upsertRecurring(rent.copy(nextDue = now))
        a.saveExpense(a.generateDue().single().copy(amount = 1200))
        b.generateDue()
        a.import(b.export(setOf("g1"), includeMe = false))
        assertEquals(1200L, daoA.rawExpenses().single().amount)
        b.import(a.export(setOf("g1"), includeMe = false))
        assertEquals(1200L, daoB.rawExpenses().single().amount)
    }

    @Test fun resumingDoesNotAddThePausedMonths() = runBlocking {
        val (repo, dao) = phone(); dao.seed()
        val later = LocalDate.of(2027, 6, 20).toEpochDay()
        repo.setRecurringActive(rent.copy(active = false), true, later)
        assertTrue(repo.generateDue(later).isEmpty())
        assertEquals(LocalDate.of(2027, 7, 10).toEpochDay(), dao.rawRecurring().single().nextDue)
    }

    @Test fun mergeKeepsAMemberWhoStillHasExpenses() = runBlocking {
        val (repo, dao) = phone(); dao.seed()
        dao.upsertMember(MemberEntity("m2", "g1", "Bo", updatedAt = 50, deleted = true))
        val expense = ExpenseEntity("e1", "g1", "Taxi", 500, "USD", baseAmount = 500, paidById = "m1", date = today,
            sharesJson = Json.encodeLongMap(mapOf("m2" to 500L)), createdAt = 1, updatedAt = 1)
        repo.import(Sync.write(Bundle(emptyList(), emptyList(), listOf(expense), emptyList(), emptyList()), false))
        assertEquals("Bo", repo.snapshot.first().memberName("m2"))
    }

    /** The tables exactly as version 2.0 created them, so an update is checked against a real old database. */
    @Test fun updatingFromVersion2KeepsAllData() = runBlocking {
        val file = ctx.getDatabasePath("splitwise.db").apply { parentFile!!.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE `GroupEntity` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `currency` TEXT NOT NULL, `kind` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE `MemberEntity` (`id` TEXT NOT NULL, `groupId` TEXT NOT NULL, `name` TEXT NOT NULL, `isMe` INTEGER NOT NULL, `upiId` TEXT NOT NULL, `paypalUser` TEXT NOT NULL, `venmoUser` TEXT NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX `index_MemberEntity_groupId` ON `MemberEntity` (`groupId`)")
            db.execSQL("CREATE TABLE `ExpenseEntity` (`id` TEXT NOT NULL, `groupId` TEXT NOT NULL, `description` TEXT NOT NULL, `amount` INTEGER NOT NULL, `currency` TEXT NOT NULL, `rate` REAL NOT NULL, `baseAmount` INTEGER NOT NULL, `paidById` TEXT NOT NULL, `category` TEXT NOT NULL, `note` TEXT NOT NULL, `date` INTEGER NOT NULL, `splitType` TEXT NOT NULL, `sharesJson` TEXT NOT NULL, `inputsJson` TEXT NOT NULL, `itemsJson` TEXT NOT NULL, `receiptPath` TEXT NOT NULL, `isSettlement` INTEGER NOT NULL, `recurringId` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX `index_ExpenseEntity_groupId` ON `ExpenseEntity` (`groupId`)")
            db.execSQL("CREATE TABLE `CommentEntity` (`id` TEXT NOT NULL, `groupId` TEXT NOT NULL, `expenseId` TEXT NOT NULL, `author` TEXT NOT NULL, `text` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX `index_CommentEntity_expenseId` ON `CommentEntity` (`expenseId`)")
            db.execSQL("CREATE TABLE `RecurringEntity` (`id` TEXT NOT NULL, `groupId` TEXT NOT NULL, `description` TEXT NOT NULL, `amount` INTEGER NOT NULL, `currency` TEXT NOT NULL, `rate` REAL NOT NULL, `baseAmount` INTEGER NOT NULL, `paidById` TEXT NOT NULL, `category` TEXT NOT NULL, `note` TEXT NOT NULL, `splitType` TEXT NOT NULL, `sharesJson` TEXT NOT NULL, `inputsJson` TEXT NOT NULL, `itemsJson` TEXT NOT NULL, `interval` TEXT NOT NULL, `nextDue` INTEGER NOT NULL, `active` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX `index_RecurringEntity_groupId` ON `RecurringEntity` (`groupId`)")
            db.execSQL("INSERT INTO GroupEntity VALUES ('g1','Flat','INR','GROUP',1,0)")
            db.execSQL("INSERT INTO RecurringEntity VALUES ('r1','g1','Rent',1000,'INR',1.0,1000,'m1','Rent','','EQUAL','{}','{}','[]','MONTHLY',20000,1,1,0)")
            db.version = 2
        }
        val dao = AppDb.get(ctx).also { dbs += it }.dao()
        assertEquals("Flat", dao.rawGroups().single().name)
        assertEquals(0, dao.rawRecurring().single().anchorDay)
        assertEquals(20000L, dao.rawRecurring().single().nextDue)
    }
}
