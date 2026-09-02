import { defineConfig } from "vite";
import vue from "@vitejs/plugin-vue";
import tailwindcss from "@tailwindcss/vite";
import { resolve } from "node:path";

export default defineConfig({
  root: resolve(__dirname, "frontend"),
  plugins: [vue(), tailwindcss()],
  build: {
    outDir: resolve(__dirname, "src/main/resources/web"),
    emptyOutDir: true,
    cssCodeSplit: false,
    rollupOptions: {
      output: {
        entryFileNames: "app.js",
        chunkFileNames: "chunks/[name]-[hash].js",
        assetFileNames: asset => asset.names?.some(name => name.endsWith(".css")) ? "app.css" : "assets/[name]-[hash][extname]"
      }
    }
  }
});
