import {
  createUserWithEmailAndPassword,
  deleteUser,
  initializeAuth,
  signInWithEmailAndPassword,
  signOut,
  type User
} from "firebase/auth";
import {
  collection, doc, getDoc, getDocs, orderBy, query, runTransaction,
  Timestamp, updateDoc, where
} from "firebase/firestore";
import AsyncStorage from "@react-native-async-storage/async-storage";
import { app, db } from "./firebase";
import * as FirebaseAuth from "firebase/auth";
const getReactNativePersistence=(FirebaseAuth as typeof FirebaseAuth & {getReactNativePersistence:(storage:typeof AsyncStorage)=>any}).getReactNativePersistence;

export type Customer = { id:string; name:string; phone?:string|null; notes?:string|null; balance:number; credit_balance:number; last_activity?:string|null };
export type LedgerEntry = { id:string; type:"DEBT"|"REPAYMENT"|"ADJUSTMENT"; amount:number; description:string; createdAt:string; dueDate?:string|null };
export type OverdueCustomer = { id:string; name:string; phone?:string|null; overdue_amount:number; oldest_due_date:string; days_overdue:number };
export type HighBorrowingCustomer = { id:string; name:string; phone?:string|null; balance:number };
export type ShopSettings = { highBorrowingThreshold:number; shopNickname:string; shopName:string; ownerName:string|null; ownerPhone:string|null; ownerEmail:string|null };
export type CustomerStatement = { shopName:string; customer:{id:string;name:string;phone?:string|null}; generatedAt:string; openingBalance:number; closingBalance:number; transactions:LedgerEntry[] };
export type AuthProfile={userId:string;email:string;ownerName:string;shopId:string;shopName:string;token?:string};

export const auth = initializeAuth(app,{persistence:getReactNativePersistence(AsyncStorage)});
let shopId:string|null=null;
export function setAuthToken(_token:string|null){ /* Firebase Auth manages and refreshes ID tokens. */ }
export function setShopId(id:string|null){shopId=id;}
function currentUser():User { if(!auth.currentUser) throw new Error("Sign in to continue."); return auth.currentUser; }
function shopRef(){const user=currentUser();const id=shopId||user.uid;if(id!==user.uid)throw new Error("This shop is not linked to the signed-in account.");return doc(db,"shops",id);}
function customerCollection(){return collection(shopRef(),"customers");}
function dateString(value:unknown):string|null {
  if(value instanceof Timestamp)return value.toDate().toISOString();
  if(value instanceof Date)return value.toISOString();
  return typeof value==="string"?value:null;
}
function mapLedger(id:string,data:any):LedgerEntry{return {id,type:data.type,amount:Number(data.amount||0),description:String(data.description||""),createdAt:dateString(data.createdAt)||new Date().toISOString(),dueDate:dateString(data.dueDate)};}
function mapCustomer(id:string,data:any):Customer{return {id,name:data.name,phone:data.phone??null,notes:data.notes??null,balance:Number(data.balance||0),credit_balance:Number(data.credit_balance||0),last_activity:dateString(data.last_activity)};}
async function profile(user:User):Promise<AuthProfile>{
  const snap=await getDoc(doc(db,"shops",user.uid));
  if(!snap.exists())throw new Error("Your shop profile is missing. Contact support.");
  const data=snap.data();
  return {userId:user.uid,email:user.email||"",ownerName:data.ownerName||"",shopId:user.uid,shopName:data.shopName||"",token:await user.getIdToken()};
}
export const authApi={
  register:async(body:{email:string;password:string;ownerName:string;shopName:string})=>{
    const credential=await createUserWithEmailAndPassword(auth,body.email.trim().toLowerCase(),body.password);
    const user=credential.user;
    const shopName=body.shopName.trim();
    try {
      await runTransaction(db,async tx=>{tx.set(doc(db,"shops",user.uid),{
        ownerUid:user.uid,shopName,shopNickname:shopName.slice(0,10),ownerName:body.ownerName.trim(),
        ownerPhone:null,ownerEmail:user.email,highBorrowingThreshold:1000,createdAt:Timestamp.now()
      });});
      shopId=user.uid;
      return profile(user);
    } catch(error) {
      await deleteUser(user).catch(()=>undefined);
      throw error;
    }
  },
  login:async(body:{email:string;password:string})=>{
    const credential=await signInWithEmailAndPassword(auth,body.email.trim().toLowerCase(),body.password);
    shopId=credential.user.uid;
    return profile(credential.user);
  },
  me:async()=>{const user=currentUser();shopId=user.uid;return profile(user);},
  logout:async()=>{await signOut(auth);shopId=null;return {ok:true};}
};

async function readSettings():Promise<ShopSettings>{
  const snap=await getDoc(shopRef());if(!snap.exists())throw new Error("Shop settings not found.");
  const d=snap.data();return {highBorrowingThreshold:Number(d.highBorrowingThreshold||1000),shopNickname:d.shopNickname||"My Shop",shopName:d.shopName||"My Spaza Shop",ownerName:d.ownerName||null,ownerPhone:d.ownerPhone||null,ownerEmail:d.ownerEmail||null};
}
function withLedgerBalance(customer:Customer,entries:LedgerEntry[]):Customer{
  const balance=entries.reduce((sum,e)=>sum+(e.type==="REPAYMENT"?-e.amount:e.amount),0);
  const latest=entries.reduce<string|null>((value,e)=>!value||e.createdAt>value?e.createdAt:value,null);
  return {...customer,balance,credit_balance:Math.max(-balance,0),last_activity:latest};
}
async function allCustomers():Promise<Customer[]>{
  const snap=await getDocs(query(customerCollection(),where("archived","==",false)));
  return Promise.all(snap.docs.map(async d=>withLedgerBalance(mapCustomer(d.id,d.data()),await ledgerFor(d.id,true))));
}
async function ledgerFor(customerId:string,ascending=false):Promise<LedgerEntry[]>{
  const ref=collection(shopRef(),"customers",customerId,"ledger");
  const snap=await getDocs(query(ref,orderBy("createdAt",ascending?"asc":"desc")));
  return snap.docs.map(d=>mapLedger(d.id,d.data()));
}
async function readCustomer(id:string):Promise<Customer>{
  const snap=await getDoc(doc(customerCollection(),id));
  if(!snap.exists()||snap.data().archived)throw new Error("Customer not found.");
  return withLedgerBalance(mapCustomer(snap.id,snap.data()),await ledgerFor(id,true));
}
function computeOverdue(customer:Customer,entries:LedgerEntry[],today=new Date()):OverdueCustomer|null{
  const debts=entries.filter(e=>e.type==="DEBT"&&e.dueDate).sort((a,b)=>a.createdAt.localeCompare(b.createdAt));
  let repaid=entries.filter(e=>e.type==="REPAYMENT").reduce((s,e)=>s+e.amount,0);
  const overdue=debts.map(e=>{
    const covered=Math.min(e.amount,repaid);repaid-=covered;
    const due=new Date(e.dueDate!);const dueDay=new Date(due.getFullYear(),due.getMonth(),due.getDate());
    const days=Math.floor((new Date(today.getFullYear(),today.getMonth(),today.getDate()).getTime()-dueDay.getTime())/86400000);
    return {amount:Math.max(0,e.amount-covered),due,days};
  }).filter(e=>e.amount>0&&e.days>0);
  if(!overdue.length)return null;
  const oldest=overdue.reduce((a,b)=>a.due<b.due?a:b);
  return {id:customer.id,name:customer.name,phone:customer.phone,overdue_amount:overdue.reduce((s,e)=>s+e.amount,0),oldest_due_date:oldest.due.toISOString(),days_overdue:oldest.days};
}
export const api={
  dashboard:async()=>{
    const customers=await allCustomers();
    const overdueRows=await Promise.all(customers.map(async c=>computeOverdue(c,await ledgerFor(c.id,true))));
    const overdue=overdueRows.filter((x):x is OverdueCustomer=>!!x);
    const threshold=Number((await readSettings()).highBorrowingThreshold||1000);
    return {totalOutstanding:customers.reduce((s,c)=>s+Math.max(c.balance,0),0),totalCustomerCredit:customers.reduce((s,c)=>s+c.credit_balance,0),customerCount:customers.length,overdueCount:overdue.length,highBorrowingCount:customers.filter(c=>c.balance>=threshold).length};
  },
  customers:async(search="",sort="NAME_ASC")=>{
    const term=search.trim().toLocaleLowerCase();
    const rows=(await allCustomers()).filter(c=>!term||c.name.toLocaleLowerCase().includes(term)||(c.phone||"").includes(term));
    const cmp=(a:Customer,b:Customer)=>a.name.localeCompare(b.name);
    switch(sort){case "NAME_DESC":rows.sort((a,b)=>cmp(b,a));break;case "BALANCE_DESC":rows.sort((a,b)=>b.balance-a.balance||cmp(a,b));break;case "BALANCE_ASC":rows.sort((a,b)=>a.balance-b.balance||cmp(a,b));break;case "RECENT":rows.sort((a,b)=>(b.last_activity||"").localeCompare(a.last_activity||""));break;default:rows.sort(cmp);}
    return rows;
  },
  overdue:async()=>{
    const customers=await allCustomers();const rows=await Promise.all(customers.map(async c=>computeOverdue(c,await ledgerFor(c.id,true))));
    return rows.filter((x):x is OverdueCustomer=>!!x).sort((a,b)=>a.oldest_due_date.localeCompare(b.oldest_due_date)||a.name.localeCompare(b.name));
  },
  highBorrowing:async()=>{
    const threshold=Number((await readSettings()).highBorrowingThreshold||1000);
    return (await allCustomers()).filter(c=>c.balance>=threshold).map(c=>({id:c.id,name:c.name,phone:c.phone,balance:c.balance})).sort((a,b)=>b.balance-a.balance||a.name.localeCompare(b.name));
  },
  settings:async()=>readSettings(),
  updateSettings:async(body:ShopSettings)=>{
    const nick=body.shopNickname.trim(),name=body.shopName.trim(),threshold=Number(body.highBorrowingThreshold);
    if(!nick||nick.length>10||!name||threshold<1||threshold>100000000)throw new Error("Check the shop name, nickname and borrowing threshold.");
    await updateDoc(shopRef(),{shopNickname:nick,shopName:name,highBorrowingThreshold:threshold,ownerName:body.ownerName?.trim()||null,ownerPhone:body.ownerPhone?.trim()||null,ownerEmail:body.ownerEmail?.trim()||null});
    return readSettings();
  },
  createCustomer:async(body:{name:string;phone?:string})=>{
    const ref=doc(customerCollection());const now=Timestamp.now();
    await runTransaction(db,async tx=>{tx.set(ref,{name:body.name.trim(),phone:body.phone||null,notes:null,archived:false,createdAt:now});});
    return mapCustomer(ref.id,(await getDoc(ref)).data());
  },
  customer:async(id:string)=>readCustomer(id),
  updateCustomer:async(id:string,body:{name:string;phone?:string;notes?:string})=>{
    const ref=doc(customerCollection(),id);await updateDoc(ref,{name:body.name.trim(),phone:body.phone||null,...(body.notes!==undefined?{notes:body.notes}: {})});return readCustomer(id);
  },
  archiveCustomer:async(id:string)=>{await updateDoc(doc(customerCollection(),id),{archived:true,archivedAt:Timestamp.now()});},
  transactions:async(id:string)=>ledgerFor(id,false),
  statement:async(id:string)=>{
    const [customer,transactions,settings]=await Promise.all([readCustomer(id),ledgerFor(id,true),readSettings()]);
    const closing=transactions.reduce((sum,e)=>sum+(e.type==="REPAYMENT"?-e.amount:e.amount),0);
    return {shopName:settings.shopName,customer:{id:customer.id,name:customer.name,phone:customer.phone},generatedAt:new Date().toISOString(),openingBalance:0,closingBalance:closing,transactions};
  },
  addDebt:(id:string,body:{amount:number;description:string})=>addLedger(id,"DEBT",body),
  addRepayment:(id:string,body:{amount:number;description:string})=>addLedger(id,"REPAYMENT",body)
};
async function addLedger(customerId:string,type:"DEBT"|"REPAYMENT",body:{amount:number;description:string}):Promise<LedgerEntry>{
  const amount=Number(body.amount),description=body.description.trim();
  if(!Number.isFinite(amount)||amount<=0||!description)throw new Error("Enter a valid amount and description.");
  const customerRef=doc(customerCollection(),customerId),entryRef=doc(collection(customerRef,"ledger")),now=Timestamp.now();
  await runTransaction(db,async tx=>{
    const snap=await tx.get(customerRef);if(!snap.exists()||snap.data().archived)throw new Error("Customer not found.");
    const dueDate=type==="DEBT"?Timestamp.fromDate(new Date(Date.now()+30*86400000)):null;
    tx.set(entryRef,{type,amount,description,createdAt:now,dueDate});
  });
  return mapLedger(entryRef.id,{type,amount,description,createdAt:now,dueDate:type==="DEBT"?Timestamp.fromDate(new Date(Date.now()+30*86400000)):null});
}
