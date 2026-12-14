import { API_BASE_URL } from "./config";
let authToken:string|null=null;
export function setAuthToken(token:string|null){authToken=token;}
export type Customer = { id:string; name:string; phone?:string|null; notes?:string|null; balance:number; credit_balance:number; last_activity?:string|null };
export type LedgerEntry = { id:string; type:"DEBT"|"REPAYMENT"|"ADJUSTMENT"; amount:number; description:string; createdAt:string; dueDate?:string|null };
export type OverdueCustomer = { id:string; name:string; phone?:string|null; overdue_amount:number; oldest_due_date:string; days_overdue:number };
export type HighBorrowingCustomer = { id:string; name:string; phone?:string|null; balance:number };
export type ShopSettings = { highBorrowingThreshold:number; shopNickname:string; shopName:string; ownerName:string|null; ownerPhone:string|null; ownerEmail:string|null };
export type CustomerStatement = { shopName:string; customer:{id:string;name:string;phone?:string|null}; generatedAt:string; openingBalance:number; closingBalance:number; transactions:LedgerEntry[] };
async function request<T>(path:string, init?:RequestInit):Promise<T> {
  const response = await fetch(`${API_BASE_URL}${path}`, {...init, headers:{"Content-Type":"application/json",...(authToken?{Authorization:`Bearer ${authToken}`} : {}),...(init?.headers||{})}});
  if (!response.ok) throw new Error((await response.text()) || `Request failed (${response.status})`);
  if (response.status===204) return undefined as T;
  return response.json() as Promise<T>;
}
let shopId:string|null=null;
export type AuthProfile={userId:string;email:string;ownerName:string;shopId:string;shopName:string;token?:string};
export const authApi={
  register:(body:{email:string;password:string;ownerName:string;shopName:string})=>request<AuthProfile>("/api/v1/auth/register",{method:"POST",body:JSON.stringify(body)}),
  login:(body:{email:string;password:string})=>request<AuthProfile>("/api/v1/auth/login",{method:"POST",body:JSON.stringify(body)}),
  me:()=>request<AuthProfile>("/api/v1/auth/me"),
  logout:()=>request<{ok:boolean}>("/api/v1/auth/logout",{method:"POST"})
};
export function setShopId(id:string|null){shopId=id;}
function shopBase(){if(!shopId)throw new Error("Sign in to load your shop.");return `/api/v1/shops/${shopId}`;}
export const api = {
  dashboard:()=>request<{totalOutstanding:number;totalCustomerCredit:number;customerCount:number;overdueCount:number;highBorrowingCount:number}>(`${shopBase()}/dashboard`),
  customers:(search="",sort="NAME_ASC")=>request<Customer[]>(`${shopBase()}/customers?search=${encodeURIComponent(search)}&sort=${sort}`),
  overdue:()=>request<OverdueCustomer[]>(`${shopBase()}/overdue`),
  highBorrowing:()=>request<HighBorrowingCustomer[]>(`${shopBase()}/high-borrowing`),
  settings:()=>request<ShopSettings>(`${shopBase()}/settings`),
  updateSettings:(body:ShopSettings)=>request<ShopSettings>(`${shopBase()}/settings`,{method:"PUT",body:JSON.stringify(body)}),
  createCustomer:(body:{name:string;phone?:string})=>request<Customer>(`${shopBase()}/customers`,{method:"POST",body:JSON.stringify(body)}),
  customer:(id:string)=>request<Customer>(`${shopBase()}/customers/${id}`),
  updateCustomer:(id:string,body:{name:string;phone?:string;notes?:string})=>request<Customer>(`${shopBase()}/customers/${id}`,{method:"PUT",body:JSON.stringify(body)}),
  archiveCustomer:(id:string)=>request<void>(`${shopBase()}/customers/${id}`,{method:"DELETE"}),
  transactions:(id:string)=>request<LedgerEntry[]>(`${shopBase()}/customers/${id}/transactions`),
  statement:(id:string)=>request<CustomerStatement>(`${shopBase()}/customers/${id}/statement`),
  addDebt:(id:string,body:{amount:number;description:string})=>request<LedgerEntry>(`${shopBase()}/customers/${id}/debts`,{method:"POST",body:JSON.stringify(body)}),
  addRepayment:(id:string,body:{amount:number;description:string})=>request<LedgerEntry>(`${shopBase()}/customers/${id}/repayments`,{method:"POST",body:JSON.stringify(body)})
};
