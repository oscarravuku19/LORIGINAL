import { getApp, getApps, initializeApp } from "firebase/app";
import { getFirestore } from "firebase/firestore";

const config = {
  apiKey: process.env.EXPO_PUBLIC_FIREBASE_API_KEY || "not-configured",
  authDomain: process.env.EXPO_PUBLIC_FIREBASE_AUTH_DOMAIN || "not-configured.firebaseapp.com",
  projectId: process.env.EXPO_PUBLIC_FIREBASE_PROJECT_ID || "not-configured",
  storageBucket: process.env.EXPO_PUBLIC_FIREBASE_STORAGE_BUCKET || "not-configured.appspot.com",
  messagingSenderId: process.env.EXPO_PUBLIC_FIREBASE_MESSAGING_SENDER_ID || "not-configured",
  appId: process.env.EXPO_PUBLIC_FIREBASE_APP_ID || "not-configured"
};
const missing=Object.entries(config).filter(([,value])=>value==="not-configured"||value==="not-configured.firebaseapp.com"||value==="not-configured.appspot.com").map(([key])=>key);
if(missing.length) console.warn("Firebase setup is pending. Configure the EXPO_PUBLIC_FIREBASE_* values in mobile/.env.local and EAS environments.");
export const app=getApps().length?getApp():initializeApp(config);
export const db=getFirestore(app);
