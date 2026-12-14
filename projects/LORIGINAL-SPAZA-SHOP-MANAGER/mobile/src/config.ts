// Set EXPO_PUBLIC_API_URL to the hosted HTTPS API URL for release builds.
// The fallback is only for local Android emulator development.
export const API_BASE_URL = (process.env.EXPO_PUBLIC_API_URL || "http://10.0.2.2:8080").replace(/\/$/,"");
