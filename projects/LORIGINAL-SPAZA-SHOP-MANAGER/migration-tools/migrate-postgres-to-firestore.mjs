import pg from "pg";
import { applicationDefault, initializeApp } from "firebase-admin/app";
import { getAuth } from "firebase-admin/auth";
import { getFirestore, Timestamp } from "firebase-admin/firestore";

const { Pool } = pg;
const apply = process.argv.includes("--apply");
const sourceUrl = process.env.SOURCE_DATABASE_URL;
const projectId = process.env.FIREBASE_PROJECT_ID;
if (!sourceUrl || !projectId) {
  throw new Error("Set SOURCE_DATABASE_URL and FIREBASE_PROJECT_ID before running this migration.");
}

const pool = new Pool({ connectionString: sourceUrl, ssl: { rejectUnauthorized: false } });
const firebase = initializeApp({ credential: applicationDefault(), projectId });
const auth = getAuth(firebase);
const db = getFirestore(firebase);

const toTimestamp = value => value ? Timestamp.fromDate(value instanceof Date ? value : new Date(value)) : null;
const chunks = (items, size) => Array.from({length:Math.ceil(items.length/size)},(_,i)=>items.slice(i*size,(i+1)*size));

try {
  const owners = (await pool.query(`
    SELECT u.id::text AS uid,u.email,u.password_hash,u.owner_name,
           s.id::text AS old_shop_id,s.name AS shop_name,s.shop_nickname,s.created_at AS shop_created_at,
           ss.high_borrowing_threshold,ss.owner_name AS settings_owner_name,
           ss.owner_phone,ss.owner_email
    FROM owner_accounts u
    JOIN shop_memberships m ON m.user_id=u.id AND m.role='OWNER'
    JOIN shops s ON s.id=m.shop_id
    LEFT JOIN shop_settings ss ON ss.shop_id=s.id
    ORDER BY m.created_at
  `)).rows;

  if (!owners.length) throw new Error("No owner accounts with OWNER shop memberships were found.");
  const ownerIds = new Set(owners.map(o=>o.uid));
  if (ownerIds.size !== owners.length) throw new Error("An owner has multiple OWNER shop memberships. Resolve this before migrating; the app currently supports one shop per owner.");

  const customersByOwner = new Map();
  const ledgersByOwner = new Map();
  let customerCount=0, ledgerCount=0;
  for (const owner of owners) {
    const customers=(await pool.query(`
      SELECT id::text,name,phone,notes,created_at,archived_at
      FROM customers WHERE shop_id=$1 ORDER BY created_at,id
    `,[owner.old_shop_id])).rows;
    const ledger=(await pool.query(`
      SELECT id::text,customer_id::text,entry_type,amount::float8 AS amount,
             description,created_at,due_date
      FROM debt_ledger WHERE shop_id=$1 ORDER BY created_at,id
    `,[owner.old_shop_id])).rows;
    customersByOwner.set(owner.uid,customers);
    ledgersByOwner.set(owner.uid,ledger);
    customerCount+=customers.length;
    ledgerCount+=ledger.length;
  }

  console.log(JSON.stringify({
    mode:apply?"APPLY":"DRY RUN",
    firebaseProject:projectId,
    owners:owners.length,
    customers:customerCount,
    ledgerEntries:ledgerCount,
    note:"Existing owner UIDs and BCrypt password hashes will be imported so existing credentials can continue working."
  },null,2));
  if (!apply) {
    console.log("No data was changed. Re-run with --apply only after checking the target Firebase project and taking a PostgreSQL backup.");
    process.exitCode=0;
  } else {
    const importRecords=[];
    for (const owner of owners) {
      try {
        const existing=await auth.getUser(owner.uid);
        if (existing.email?.toLowerCase()!==owner.email.toLowerCase() || existing.customClaims?.migrationSource!=="postgres") {
          throw new Error(`Firebase UID ${owner.uid} already belongs to a different email address.`);
        }
        const existingShop=await db.collection("shops").doc(owner.uid).get();
        if (existingShop.exists && existingShop.data().migrationSource!=="postgres") {
          throw new Error(`Firebase shop ${owner.uid} already exists and is not marked as a PostgreSQL migration.`);
        }
      } catch (e) {
        if (e.code!=="auth/user-not-found") throw e;
        importRecords.push({
          uid:owner.uid,email:owner.email,displayName:owner.owner_name||owner.settings_owner_name||undefined,
          customClaims:{migrationSource:"postgres"},passwordHash:Buffer.from(owner.password_hash,"utf8")
        });
      }
    }
    for (const batch of chunks(importRecords,1000)) {
      const result=await auth.importUsers(batch,{hash:{algorithm:"BCRYPT"}});
      if (result.errors.length) throw new Error("Firebase Auth import reported errors: "+JSON.stringify(result.errors));
    }

    for (const owner of owners) {
      const shopRef=db.collection("shops").doc(owner.uid);
      await shopRef.set({
        ownerUid:owner.uid,
        migrationSource:"postgres",
        shopName:owner.shop_name,
        shopNickname:owner.shop_nickname||"My Shop",
        ownerName:owner.settings_owner_name||owner.owner_name||null,
        ownerPhone:owner.owner_phone||null,
        ownerEmail:owner.owner_email||owner.email,
        highBorrowingThreshold:Number(owner.high_borrowing_threshold||1000),
        createdAt:toTimestamp(owner.shop_created_at)||Timestamp.now()
      });

      const customerDocs=customersByOwner.get(owner.uid);
      for (const batch of chunks(customerDocs,450)) {
        const write=db.batch();
        for (const customer of batch) {
          const ref=shopRef.collection("customers").doc(customer.id);
          write.set(ref,{
            name:customer.name,phone:customer.phone||null,notes:customer.notes||null,
            archived:!!customer.archived_at,createdAt:toTimestamp(customer.created_at)||Timestamp.now(),
            ...(customer.archived_at?{archivedAt:toTimestamp(customer.archived_at)}:{})
          });
        }
        await write.commit();
      }

      const ledgerDocs=ledgersByOwner.get(owner.uid);
      for (const batch of chunks(ledgerDocs,450)) {
        const write=db.batch();
        for (const entry of batch) {
          const ref=shopRef.collection("customers").doc(entry.customer_id).collection("ledger").doc(entry.id);
          write.set(ref,{
            type:entry.entry_type,amount:Number(entry.amount),description:entry.description,
            createdAt:toTimestamp(entry.created_at)||Timestamp.now(),
            dueDate:toTimestamp(entry.due_date)
          });
        }
        await write.commit();
      }
    }
    console.log("Migration completed. Verify owner sign-in, shop settings, customer counts, balances, credits and statements before switching users to this release.");
  }
} finally {
  await pool.end();
}
