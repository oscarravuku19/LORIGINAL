import { useColorScheme } from "react-native";
export function useAppTheme(forceLight = false) {
  const systemColorScheme = useColorScheme();
  const dark = !forceLight && systemColorScheme === "dark";
  return {
    dark,
    colors: {
      charcoal: "#1e1e1c", sand: "#d8cbb3", blue: "#2f6bff",
      background: dark ? "#1e1e1c" : "#f5f1e9",
      surface: dark ? "#292926" : "#ffffff",
      text: dark ? "#f4f0e8" : "#1e1e1c",
      muted: dark ? "#b5ad9e" : "#777166",
      border: dark ? "#484640" : "#e3dccf",
      danger: "#d94b4b", green: "#27845b"
    }
  };
}
