import {defineConfig} from 'vite';import react from '@vitejs/plugin-react';
export default defineConfig({plugins:[react()],define:{'process.env.NODE_ENV':JSON.stringify('production')},build:{outDir:'dist-ota',lib:{entry:'src/ota.jsx',name:'Ota',formats:['iife'],fileName:()=>'ota.js'},rollupOptions:{output:{inlineDynamicImports:true}}}});
