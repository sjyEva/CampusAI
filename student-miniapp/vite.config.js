import { defineConfig, loadEnv } from 'vite'
import uni from '@dcloudio/vite-plugin-uni'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), 'CAMPUSAI_')
  const client = loadEnv(mode, process.cwd(), 'VITE_CAMPUSAI_API_BASE_URL')

  return {
    plugins: [uni()],
    // Expose only the API base URL. Serializing import.meta.env also includes
    // uni-app's absolute VITE_ROOT_DIR and unrelated VITE_* variables.
    define: {
      __CAMPUSAI_API_BASE_URL__: JSON.stringify(client.VITE_CAMPUSAI_API_BASE_URL || '')
    },
    build: { minify: process.env.NODE_ENV === 'production' ? 'esbuild' : false },
    server: {
      host: '127.0.0.1',
      port: 5174,
      strictPort: true,
      proxy: {
        '^/api(?:/|$)': {
          target: env.CAMPUSAI_BACKEND_URL || 'http://127.0.0.1:8080',
          changeOrigin: true,
          rewrite: path => path.replace(/^\/api/, '')
        }
      }
    }
  }
})
