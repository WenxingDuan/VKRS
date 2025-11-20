/** @type {import('tailwindcss').Config} */
export default {
  content: ["./index.html", "./src/**/*.{ts,tsx}"],
  theme: {
    extend: {
      colors: {
        brand: {
          50: "#edf6ff",
          100: "#d6e9ff",
          200: "#aad4ff",
          300: "#7cbcff",
          400: "#4fa7ff",
          500: "#2c86e8",
          600: "#1c68c0",
          700: "#134c92",
          800: "#0c3266",
          900: "#061c3b",
        },
      },
    },
  },
  plugins: [],
}
