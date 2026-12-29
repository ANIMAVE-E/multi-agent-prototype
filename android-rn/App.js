import React,{useEffect,useRef,useState} from 'react';
import {View,Text,TextInput,TouchableOpacity,ScrollView,StyleSheet,Dimensions,Alert,Platform,KeyboardAvoidingView,Keyboard,StatusBar,Linking,NativeModules,PermissionsAndroid,PanResponder,DeviceEventEmitter} from 'react-native';
import Svg,{Path,Circle,Rect,Line,Polyline} from 'react-native-svg';
const Native=NativeModules.MultiAgentNative||null;
Text.defaultProps={...(Text.defaultProps||{}),allowFontScaling:false};
TextInput.defaultProps={...(TextInput.defaultProps||{}),allowFontScaling:false};
let AsyncStorage=null;try{AsyncStorage=require('@react-native-async-storage/async-storage').default;}catch(e){}
const W=Dimensions.get('window').width;const H=Dimensions.get('window').height;
const TOP_INSET=Platform.OS==='android'?(StatusBar.currentHeight||24):0;
const NAV_INSET=Platform.OS==='android'?Math.min((Native&&Native.navInset)||16,48):0;
const C={bg:'#000',card:'#0e0e12',card2:'#1b1b21',border:'#26262e',text:'#fff',muted:'#9a9aa5',
 composer:'#23232b',shelf:'#141419',green:'#22c55e',red:'#ef4444',picker:'#1e1e24'};
const PROVIDERS=[['Meta','https://api.meta.ai/v1','responses','muse-spark-1.3'],
 ['Google Gemini','https://generativelanguage.googleapis.com/v1beta/openai','gemini','gemini-2.5-flash'],
 ['OpenAI','https://api.openai.com/v1','openai','gpt-4o'],
 ['Anthropic Claude','https://api.anthropic.com/v1','anthropic','claude-sonnet-4-5'],
 ['OpenRouter','https://openrouter.ai/api/v1','openai','openai/gpt-4o-mini'],
 ['Groq','https://api.groq.com/openai/v1','openai','llama-3.3-70b-versatile'],
 ['DeepSeek','https://api.deepseek.com/v1','openai','deepseek-chat'],
 ['Mistral','https://api.mistral.ai/v1','openai','mistral-large-latest'],
 ['xAI Grok','https://api.x.ai/v1','openai','grok-4'],
 ['Together AI','https://api.together.xyz/v1','openai','meta-llama/Llama-3.3-70B-Instruct-Turbo'],
 ['Fireworks','https://api.fireworks.ai/inference/v1','openai','accounts/fireworks/models/llama-v3p3-70b-instruct'],
 ['Cerebras','https://api.cerebras.ai/v1','openai','llama-3.3-70b'],
 ['Perplexity','https://api.perplexity.ai','openai','sonar'],
 ['SambaNova','https://api.sambanova.ai/v1','openai','Meta-Llama-3.3-70B-Instruct'],
 ['Hugging Face','https://router.huggingface.co/v1','openai','meta-llama/Llama-3.3-70B-Instruct'],
 ['Ollama (local)','http://localhost:11434/v1','openai',''],
 ['LM Studio (local)','http://localhost:1234/v1','openai','']];
const prov=n=>PROVIDERS.find(p=>p[0]===n)||['','','openai',''];
let uid=1;const id=()=>'id'+(uid++)+'-'+Date.now();
const mkAgent=(name,role,main)=>({id:id(),name,role,provider:'',
 base:'',apiKey:'',model:'',
 effort:'Low',persona:'',context:'',chatbot:'',addedModels:[],testResults:{},lastTest:'not tested yet'});
function seed(){const m=mkAgent('Main Agent','Leader',true);
 return{agents:[m],selectedAgentId:m.id,chats:[{id:id(),title:'New chat',messages:[]}],
  currentChatId:null,mcp:[],stats:{},draft:''};}
// ---- icons (lucide-style paths, 24 viewBox) ----
const ICONS={
 menu:'M4 6h16M4 12h16M4 18h16',
 phone:'M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6A19.79 19.79 0 0 1 2.08 4.18 2 2 0 0 1 4.06 2h3a2 2 0 0 1 2 1.72c.13.96.36 1.9.7 2.81a2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45c.91.34 1.85.57 2.81.7A2 2 0 0 1 22 16.92z',
 clip:'m21.44 11.05-9.19 9.19a6 6 0 0 1-8.49-8.49l8.57-8.57A4 4 0 1 1 18 8.84l-8.59 8.57a2 2 0 0 1-2.83-2.83l8.49-8.48',
 mic:'M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z M19 10v2a7 7 0 0 1-14 0v-2 M12 19v3',
 up:'M12 19V5 M5 12l7-7 7 7',
 gear:'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6Z M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1Z',
 chat:'M21 11.5a8.38 8.38 0 0 1-.9 3.8 8.5 8.5 0 0 1-7.6 4.7 8.38 8.38 0 0 1-3.8-.9L3 21l1.9-5.7a8.38 8.38 0 0 1-.9-3.8 8.5 8.5 0 0 1 4.7-7.6 8.38 8.38 0 0 1 3.8-.9h.5a8.48 8.48 0 0 1 8 8v.5z',
 users:'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2 M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8Z M22 21v-2a4 4 0 0 0-3-3.87 M16 3.13a4 4 0 0 1 0 7.75',
 activity:'M22 12h-4l-3 9L9 3l-3 9H2',
 plug:'M9 2v6 M15 2v6 M5 8h14v3a7 7 0 0 1-14 0V8Z M12 18v4',
 book:'M4 19.5A2.5 2.5 0 0 1 6.5 17H20 M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z',
 trash:'M3 6h18 M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2 M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6',
 link:'M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71 M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71',
 play:'m6 4 14 8-14 8V4z',
 check:'M20 6 9 17l-5-5',
 back:'m15 18-6-6 6-6',
 bot:'M12 8V4H8 M4 8h16v12H4z M2 14h2 M20 14h2 M9 13v2 M15 13v2',
 folder:'M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z',
 filter:'M3 5h18l-7 8v5l-4 2v-7L3 5z',
 spark:'M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9L12 3z',
 refresh:'M20 12a8 8 0 1 1-2.3-5.6L20 8.5 M20 3.5v5h-5',
 cpu:'M4 4h16v16H4z M9 9h6v6H9z M9 1v3 M15 1v3 M9 20v3 M15 20v3 M1 9h3 M1 15h3 M20 9h3 M20 15h3'};
function Icon({n,size=18,color=C.text,sw=1.8}){
 return <Svg width={size} height={size} viewBox="0 0 24 24" fill="none">
  <Path d={ICONS[n]} stroke={color} strokeWidth={sw} strokeLinecap="round" strokeLinejoin="round"/></Svg>;}
const PROV_ICONS={"Meta": {"vb": "0 0 24 24", "d": ["M6.915 4.03c-1.968 0-3.683 1.28-4.871 3.113C.704 9.208 0 11.883 0 14.449c0 .706.07 1.369.21 1.973a6.624 6.624 0 0 0 .265.86 5.297 5.297 0 0 0 .371.761c.696 1.159 1.818 1.927 3.593 1.927 1.497 0 2.633-.671 3.965-2.444.76-1.012 1.144-1.626 2.663-4.32l.756-1.339.186-.325c.061.1.121.196.183.3l2.152 3.595c.724 1.21 1.665 2.556 2.47 3.314 1.046.987 1.992 1.22 3.06 1.22 1.075 0 1.876-.355 2.455-.843a3.743 3.743 0 0 0 .81-.973c.542-.939.861-2.127.861-3.745 0-2.72-.681-5.357-2.084-7.45-1.282-1.912-2.957-2.93-4.716-2.93-1.047 0-2.088.467-3.053 1.308-.652.57-1.257 1.29-1.82 2.05-.69-.875-1.335-1.547-1.958-2.056-1.182-.966-2.315-1.303-3.454-1.303zm10.16 2.053c1.147 0 2.188.758 2.992 1.999 1.132 1.748 1.647 4.195 1.647 6.4 0 1.548-.368 2.9-1.839 2.9-.58 0-1.027-.23-1.664-1.004-.496-.601-1.343-1.878-2.832-4.358l-.617-1.028a44.908 44.908 0 0 0-1.255-1.98c.07-.109.141-.224.211-.327 1.12-1.667 2.118-2.602 3.358-2.602zm-10.201.553c1.265 0 2.058.791 2.675 1.446.307.327.737.871 1.234 1.579l-1.02 1.566c-.757 1.163-1.882 3.017-2.837 4.338-1.191 1.649-1.81 1.817-2.486 1.817-.524 0-1.038-.237-1.383-.794-.263-.426-.464-1.13-.464-2.046 0-2.221.63-4.535 1.66-6.088.454-.687.964-1.226 1.533-1.533a2.264 2.264 0 0 1 1.088-.285z"]}, "Google Gemini": {"vb": "0 0 24 24", "d": ["M11.04 19.32Q12 21.51 12 24q0-2.49.93-4.68.96-2.19 2.58-3.81t3.81-2.55Q21.51 12 24 12q-2.49 0-4.68-.93a12.3 12.3 0 0 1-3.81-2.58 12.3 12.3 0 0 1-2.58-3.81Q12 2.49 12 0q0 2.49-.96 4.68-.93 2.19-2.55 3.81a12.3 12.3 0 0 1-3.81 2.58Q2.49 12 0 12q2.49 0 4.68.96 2.19.93 3.81 2.55t2.55 3.81"]}, "OpenAI": {"vb": "0 0 24 24", "d": ["M9.205 8.658v-2.26c0-.19.072-.333.238-.428l4.543-2.616c.619-.357 1.356-.523 2.117-.523 2.854 0 4.662 2.212 4.662 4.566 0 .167 0 .357-.024.547l-4.71-2.759a.797.797 0 00-.856 0l-5.97 3.473zm10.609 8.8V12.06c0-.333-.143-.57-.429-.737l-5.97-3.473 1.95-1.118a.433.433 0 01.476 0l4.543 2.617c1.309.76 2.189 2.378 2.189 3.948 0 1.808-1.07 3.473-2.76 4.163zM7.802 12.703l-1.95-1.142c-.167-.095-.239-.238-.239-.428V5.899c0-2.545 1.95-4.472 4.591-4.472 1 0 1.927.333 2.712.928L8.23 5.067c-.285.166-.428.404-.428.737v6.898zM12 15.128l-2.795-1.57v-3.33L12 8.658l2.795 1.57v3.33L12 15.128zm1.796 7.23c-1 0-1.927-.332-2.712-.927l4.686-2.712c.285-.166.428-.404.428-.737v-6.898l1.974 1.142c.167.095.238.238.238.428v5.233c0 2.545-1.974 4.472-4.614 4.472zm-5.637-5.303l-4.544-2.617c-1.308-.761-2.188-2.378-2.188-3.948A4.482 4.482 0 014.21 6.327v5.423c0 .333.143.571.428.738l5.947 3.449-1.95 1.118a.432.432 0 01-.476 0zm-.262 3.9c-2.688 0-4.662-2.021-4.662-4.519 0-.19.024-.38.047-.57l4.686 2.71c.286.167.571.167.856 0l5.97-3.448v2.26c0 .19-.07.333-.237.428l-4.543 2.616c-.619.357-1.356.523-2.117.523zm5.899 2.83a5.947 5.947 0 005.827-4.756C22.287 18.339 24 15.84 24 13.296c0-1.665-.713-3.282-1.998-4.448.119-.5.19-.999.19-1.498 0-3.401-2.759-5.947-5.946-5.947-.642 0-1.26.095-1.88.31A5.962 5.962 0 0010.205 0a5.947 5.947 0 00-5.827 4.757C1.713 5.447 0 7.945 0 10.49c0 1.666.713 3.283 1.998 4.448-.119.5-.19 1-.19 1.499 0 3.401 2.759 5.946 5.946 5.946.642 0 1.26-.095 1.88-.309a5.96 5.96 0 004.162 1.713z"]}, "Anthropic Claude": {"vb": "0 0 24 24", "d": ["M17.3041 3.541h-3.6718l6.696 16.918H24Zm-10.6082 0L0 20.459h3.7442l1.3693-3.5527h7.0052l1.3693 3.5528h3.7442L10.5363 3.5409Zm-.3712 10.2232 2.2914-5.9456 2.2914 5.9456Z"]}, "OpenRouter": {"vb": "0 0 24 24", "d": ["M16.778 1.844v1.919q-.569-.026-1.138-.032-.708-.008-1.415.037c-1.93.126-4.023.728-6.149 2.237-2.911 2.066-2.731 1.95-4.14 2.75-.396.223-1.342.574-2.185.798-.841.225-1.753.333-1.751.333v4.229s.768.108 1.61.333c.842.224 1.789.575 2.185.799 1.41.798 1.228.683 4.14 2.75 2.126 1.509 4.22 2.11 6.148 2.236.88.058 1.716.041 2.555.005v1.918l7.222-4.168-7.222-4.17v2.176c-.86.038-1.611.065-2.278.021-1.364-.09-2.417-.357-3.979-1.465-2.244-1.593-2.866-2.027-3.68-2.508.889-.518 1.449-.906 3.822-2.59 1.56-1.109 2.614-1.377 3.978-1.466.667-.044 1.418-.017 2.278.02v2.176L24 6.014Z"]}, "Groq": {"vb": "0 0 24 24", "d": ["M12.036 2c-3.853-.035-7 3-7.036 6.781-.035 3.782 3.055 6.872 6.908 6.907h2.42v-2.566h-2.292c-2.407.028-4.38-1.866-4.408-4.23-.029-2.362 1.901-4.298 4.308-4.326h.1c2.407 0 4.358 1.915 4.365 4.278v6.305c0 2.342-1.944 4.25-4.323 4.279a4.375 4.375 0 01-3.033-1.252l-1.851 1.818A7 7 0 0012.029 22h.092c3.803-.056 6.858-3.083 6.879-6.816v-6.5C18.907 4.963 15.817 2 12.036 2z"]}, "DeepSeek": {"vb": "0 0 24 24", "d": ["M23.748 4.651c-.254-.124-.364.113-.512.233-.051.04-.094.09-.137.137-.372.397-.806.657-1.373.626-.829-.046-1.537.214-2.163.848-.133-.782-.575-1.248-1.247-1.548-.352-.155-.708-.311-.955-.65-.172-.24-.219-.509-.305-.774-.055-.16-.11-.323-.293-.35-.2-.031-.278.136-.356.276-.313.572-.434 1.202-.422 1.84.027 1.436.633 2.58 1.838 3.393.137.094.172.187.129.323-.082.28-.18.553-.266.833-.055.179-.137.218-.328.14a5.5 5.5 0 0 1-1.737-1.179c-.857-.828-1.631-1.743-2.597-2.46a12 12 0 0 0-.689-.47c-.985-.957.13-1.743.387-1.836.27-.098.094-.433-.778-.428-.872.003-1.67.295-2.687.685a3 3 0 0 1-.465.136 9.6 9.6 0 0 0-2.883-.101c-1.885.21-3.39 1.1-4.497 2.622C.082 8.776-.231 10.854.152 13.02c.403 2.284 1.568 4.175 3.36 5.653 1.857 1.533 3.997 2.284 6.438 2.14 1.482-.085 3.132-.284 4.994-1.86.47.234.962.328 1.78.398.629.058 1.235-.031 1.705-.129.735-.155.684-.836.418-.961-2.155-1.004-1.682-.595-2.112-.926 1.095-1.295 2.768-3.598 3.284-6.733.05-.346.115-.834.108-1.114-.004-.171.035-.238.23-.257a4.2 4.2 0 0 0 1.545-.475c1.397-.763 1.96-2.016 2.093-3.517.02-.23-.004-.467-.247-.588M11.58 18.168c-2.088-1.642-3.101-2.183-3.52-2.16-.39.024-.32.472-.234.763.09.288.207.487.371.74.114.167.192.416-.113.603-.673.416-1.842-.14-1.897-.168-1.361-.801-2.5-1.86-3.301-3.306-.775-1.393-1.225-2.888-1.299-4.482-.02-.385.094-.522.477-.592a4.7 4.7 0 0 1 1.53-.038c2.131.311 3.946 1.264 5.467 2.774.868.86 1.525 1.887 2.202 2.89.72 1.066 1.494 2.082 2.48 2.915.348.291.626.513.892.677-.802.09-2.14.109-3.055-.615zm1.001-6.44a.306.306 0 0 1 .415-.287.3.3 0 0 1 .113.074.3.3 0 0 1 .086.214c0 .17-.136.307-.308.307a.303.303 0 0 1-.306-.307m3.11 1.596c-.2.081-.4.151-.591.16a1.25 1.25 0 0 1-.798-.254c-.274-.23-.47-.358-.551-.758a1.7 1.7 0 0 1 .015-.588c.07-.327-.007-.537-.238-.727-.188-.156-.426-.199-.689-.199a.6.6 0 0 1-.254-.078.253.253 0 0 1-.114-.358 1 1 0 0 1 .192-.21c.356-.202.767-.136 1.146.016.352.144.618.408 1.001.782.392.451.462.576.685.915.176.264.336.536.446.848.066.194-.02.353-.25.45"]}, "Mistral": {"vb": "0 0 24 24", "d": ["M17.143 3.429v3.428h-3.429v3.429h-3.428V6.857H6.857V3.43H3.43v13.714H0v3.428h10.286v-3.428H6.857v-3.429h3.429v3.429h3.429v-3.429h3.428v3.429h-3.428v3.428H24v-3.428h-3.43V3.429z"]}, "xAI Grok": {"vb": "0 0 24 24", "d": ["M14.234 10.162 22.977 0h-2.072l-7.591 8.824L7.251 0H.258l9.168 13.343L.258 24H2.33l8.016-9.318L16.749 24h6.993zm-2.837 3.299-.929-1.329L3.076 1.56h3.182l5.965 8.532.929 1.329 7.754 11.09h-3.182z"]}, "Together AI": {"vb": "0 0 24 24", "d": ["M23.197 4.503A6 6 0 0015 2.307a5.973 5.973 0 00-2.995 4.933l5.996.008v.515h-5.996c.039.937.298 1.87.8 2.74a6 6 0 1010.39-6z", "M.805 4.5A6 6 0 003 12.697a5.972 5.972 0 005.77.127L5.779 7.627l.446-.257 2.997 5.192A6 6 0 10.804 4.5z", "M12 23.894a6 6 0 005.999-6c0-2.13-1.1-3.996-2.775-5.06l-3.005 5.189-.444-.258 2.997-5.192A6 6 0 1012 23.894z"]}, "Fireworks": {"vb": "0 0 24 24", "d": ["M14.8 5l-2.801 6.795L9.195 5H7.397l3.072 7.428a1.64 1.64 0 003.038.002L16.598 5H14.8zm1.196 10.352l5.124-5.244-.699-1.669-5.596 5.739a1.664 1.664 0 00-.343 1.807 1.642 1.642 0 001.516 1.012L16 17l8-.02-.699-1.669-7.303.041h-.002zM2.88 10.104l.699-1.669 5.596 5.739c.468.479.603 1.189.343 1.807a1.643 1.643 0 01-1.516 1.012l-8-.018-.002.002.699-1.669 7.303.042-5.122-5.246z"]}, "Cerebras": {"vb": "0 0 24 24", "d": ["M14.121 2.701a9.299 9.299 0 000 18.598V22.7c-5.91 0-10.7-4.791-10.7-10.701S8.21 1.299 14.12 1.299V2.7zm4.752 3.677A7.353 7.353 0 109.42 17.643l-.901 1.074a8.754 8.754 0 01-1.08-12.334 8.755 8.755 0 0112.335-1.08l-.901 1.075zm-2.255.844a5.407 5.407 0 00-5.048 9.563l-.656 1.24a6.81 6.81 0 016.358-12.043l-.654 1.24zM14.12 8.539a3.46 3.46 0 100 6.922v1.402a4.863 4.863 0 010-9.726v1.402z", "M15.407 10.836a2.24 2.24 0 00-.51-.409 1.084 1.084 0 00-.544-.152c-.255 0-.483.047-.684.14a1.58 1.58 0 00-.84.912c-.074.203-.11.416-.11.631 0 .218.036.43.11.631a1.594 1.594 0 00.84.913c.2.093.43.14.684.14.216 0 .417-.046.602-.135.188-.09.35-.225.475-.392l.928 1.006c-.14.14-.3.261-.482.363a3.367 3.367 0 01-1.083.38c-.17.026-.317.04-.44.04a3.315 3.315 0 01-1.182-.21 2.825 2.825 0 01-.961-.597 2.816 2.816 0 01-.644-.929 2.987 2.987 0 01-.238-1.21c0-.444.08-.847.238-1.21.15-.35.368-.666.643-.929.278-.261.605-.464.962-.596a3.315 3.315 0 011.182-.21c.355 0 .712.068 1.072.204.361.138.685.36.944.649l-.962.97z"]}, "Perplexity": {"vb": "0 0 24 24", "d": ["M22.3977 7.0896h-2.3106V.0676l-7.5094 6.3542V.1577h-1.1554v6.1966L4.4904 0v7.0896H1.6023v10.3976h2.8882V24l6.932-6.3591v6.2005h1.1554v-6.0469l6.9318 6.1807v-6.4879h2.8882V7.0896zm-3.4657-4.531v4.531h-5.355l5.355-4.531zm-13.2862.0676 4.8691 4.4634H5.6458V2.6262zM2.7576 16.332V8.245h7.8476l-6.1149 6.1147v1.9723H2.7576zm2.8882 5.0404v-3.8852h.0001v-2.6488l5.7763-5.7764v7.0111l-5.7764 5.2993zm12.7086.0248-5.7766-5.1509V9.0618l5.7766 5.7766v6.5588zm2.8882-5.0652h-1.733v-1.9723L13.3948 8.245h7.8478v8.087z"]}, "SambaNova": {"vb": "0 0 24 24", "d": ["M23 23h-1.223V8.028c0-3.118-2.568-5.806-5.744-5.806H8.027c-3.176 0-5.744 2.565-5.744 5.686 0 3.119 2.568 5.684 5.744 5.684h.794c1.346 0 2.445 1.1 2.445 2.444 0 1.346-1.1 2.446-2.445 2.446H1v-1.223h7.761c.671 0 1.223-.551 1.223-1.16 0-.67-.552-1.16-1.223-1.16h-.794C4.177 14.872 1 11.756 1 7.909 1 4.058 4.176 1 8.027 1h8.066C19.88 1 23 4.239 23 8.028V23z", "M8.884 12.672c1.71.06 3.361 1.588 3.361 3.422 0 1.833-1.528 3.421-3.421 3.421H1v1.223h7.761c2.568 0 4.705-2.077 4.705-4.644 0-.672-.123-1.283-.43-1.894-.245-.551-.67-1.1-1.099-1.528-.489-.429-1.039-.734-1.65-.977-.525-.175-1.048-.193-1.594-.212-.218-.008-.441-.016-.669-.034-.428 0-1.406-.245-1.956-.61a3.369 3.369 0 01-1.223-1.406c-.183-.489-.305-.977-.305-1.528A3.417 3.417 0 017.96 4.482h8.066c1.895 0 3.422 1.65 3.422 3.483v15.032h1.223V8.027c0-2.568-2.077-4.768-4.645-4.768h-8c-2.568 0-4.705 2.077-4.705 4.646 0 .67.123 1.282.43 1.894a4.45 4.45 0 001.099 1.528c.429.428 1.039.734 1.588.976.306.123.611.183.976.246.857.06 1.406.123 1.466.123h.003z", "M1 23h7.761v-.003c3.85 0 7.03-3.116 7.09-7.026 0-3.79-3.117-6.906-6.967-6.906H8.09c-.672 0-1.222-.552-1.222-1.16 0-.608.487-1.16 1.159-1.16h8.069c.608 0 1.159.611 1.159 1.283v14.97h1.223V8.024c0-1.345-1.1-2.505-2.445-2.505H7.967a2.451 2.451 0 00-2.445 2.445 2.45 2.45 0 002.445 2.445h.794c3.176 0 5.744 2.568 5.744 5.684s-2.568 5.684-5.744 5.684H1V23z"]}, "Hugging Face": {"vb": "0 0 24 24", "d": ["M12.025 1.13c-5.77 0-10.449 4.647-10.449 10.378 0 1.112.178 2.181.503 3.185.064-.222.203-.444.416-.577a.96.96 0 0 1 .524-.15c.293 0 .584.124.84.284.278.173.48.408.71.694.226.282.458.611.684.951v-.014c.017-.324.106-.622.264-.874s.403-.487.762-.543c.3-.047.596.06.787.203s.31.313.4.467c.15.257.212.468.233.542.01.026.653 1.552 1.657 2.54.616.605 1.01 1.223 1.082 1.912.055.537-.096 1.059-.38 1.572.637.121 1.294.187 1.967.187.657 0 1.298-.063 1.921-.178-.287-.517-.44-1.041-.384-1.581.07-.69.465-1.307 1.081-1.913 1.004-.987 1.647-2.513 1.657-2.539.021-.074.083-.285.233-.542.09-.154.208-.323.4-.467a1.08 1.08 0 0 1 .787-.203c.359.056.604.29.762.543s.247.55.265.874v.015c.225-.34.457-.67.683-.952.23-.286.432-.52.71-.694.257-.16.547-.284.84-.285a.97.97 0 0 1 .524.151c.228.143.373.388.43.625l.006.04a10.3 10.3 0 0 0 .534-3.273c0-5.731-4.678-10.378-10.449-10.378M8.327 6.583a1.5 1.5 0 0 1 .713.174 1.487 1.487 0 0 1 .617 2.013c-.183.343-.762-.214-1.102-.094-.38.134-.532.914-.917.71a1.487 1.487 0 0 1 .69-2.803m7.486 0a1.487 1.487 0 0 1 .689 2.803c-.385.204-.536-.576-.916-.71-.34-.12-.92.437-1.103.094a1.487 1.487 0 0 1 .617-2.013 1.5 1.5 0 0 1 .713-.174m-10.68 1.55a.96.96 0 1 1 0 1.921.96.96 0 0 1 0-1.92m13.838 0a.96.96 0 1 1 0 1.92.96.96 0 0 1 0-1.92M8.489 11.458c.588.01 1.965 1.157 3.572 1.164 1.607-.007 2.984-1.155 3.572-1.164.196-.003.305.12.305.454 0 .886-.424 2.328-1.563 3.202-.22-.756-1.396-1.366-1.63-1.32q-.011.001-.02.006l-.044.026-.01.008-.03.024q-.018.017-.035.036l-.032.04a1 1 0 0 0-.058.09l-.014.025q-.049.088-.11.19a1 1 0 0 1-.083.116 1.2 1.2 0 0 1-.173.18q-.035.029-.075.058a1.3 1.3 0 0 1-.251-.243 1 1 0 0 1-.076-.107c-.124-.193-.177-.363-.337-.444-.034-.016-.104-.008-.2.022q-.094.03-.216.087-.06.028-.125.063l-.13.074q-.067.04-.136.086a3 3 0 0 0-.135.096 3 3 0 0 0-.26.219 2 2 0 0 0-.12.121 2 2 0 0 0-.106.128l-.002.002a2 2 0 0 0-.09.132l-.001.001a1.2 1.2 0 0 0-.105.212q-.013.036-.024.073c-1.139-.875-1.563-2.317-1.563-3.203 0-.334.109-.457.305-.454m.836 10.354c.824-1.19.766-2.082-.365-3.194-1.13-1.112-1.789-2.738-1.789-2.738s-.246-.945-.806-.858-.97 1.499.202 2.362c1.173.864-.233 1.45-.685.64-.45-.812-1.683-2.896-2.322-3.295s-1.089-.175-.938.647 2.822 2.813 2.562 3.244-1.176-.506-1.176-.506-2.866-2.567-3.49-1.898.473 1.23 2.037 2.16c1.564.932 1.686 1.178 1.464 1.53s-3.675-2.511-4-1.297c-.323 1.214 3.524 1.567 3.287 2.405-.238.839-2.71-1.587-3.216-.642-.506.946 3.49 2.056 3.522 2.064 1.29.33 4.568 1.028 5.713-.624m5.349 0c-.824-1.19-.766-2.082.365-3.194 1.13-1.112 1.789-2.738 1.789-2.738s.246-.945.806-.858.97 1.499-.202 2.362c-1.173.864.233 1.45.685.64.451-.812 1.683-2.896 2.322-3.295s1.089-.175.938.647-2.822 2.813-2.562 3.244 1.176-.506 1.176-.506 2.866-2.567 3.49-1.898-.473 1.23-2.037 2.16c-1.564.932-1.686 1.178-1.464 1.53s3.675-2.511 4-1.297c.323 1.214-3.524 1.567-3.287 2.405.238.839 2.71-1.587 3.216-.642.506.946-3.49 2.056-3.522 2.064-1.29.33-4.568 1.028-5.713-.624"]}, "Ollama (local)": {"vb": "0 0 24 24", "d": ["M16.361 10.26a.894.894 0 0 0-.558.47l-.072.148.001.207c0 .193.004.217.059.353.076.193.152.312.291.448.24.238.51.3.872.205a.86.86 0 0 0 .517-.436.752.752 0 0 0 .08-.498c-.064-.453-.33-.782-.724-.897a1.06 1.06 0 0 0-.466 0zm-9.203.005c-.305.096-.533.32-.65.639a1.187 1.187 0 0 0-.06.52c.057.309.31.59.598.667.362.095.632.033.872-.205.14-.136.215-.255.291-.448.055-.136.059-.16.059-.353l.001-.207-.072-.148a.894.894 0 0 0-.565-.472 1.02 1.02 0 0 0-.474.007Zm4.184 2c-.131.071-.223.25-.195.383.031.143.157.288.353.407.105.063.112.072.117.136.004.038-.01.146-.029.243-.02.094-.036.194-.036.222.002.074.07.195.143.253.064.052.076.054.255.059.164.005.198.001.264-.03.169-.082.212-.234.15-.525-.052-.243-.042-.28.087-.355.137-.08.281-.219.324-.314a.365.365 0 0 0-.175-.48.394.394 0 0 0-.181-.033c-.126 0-.207.03-.355.124l-.085.053-.053-.032c-.219-.13-.259-.145-.391-.143a.396.396 0 0 0-.193.032zm.39-2.195c-.373.036-.475.05-.654.086-.291.06-.68.195-.951.328-.94.46-1.589 1.226-1.787 2.114-.04.176-.045.234-.045.53 0 .294.005.357.043.524.264 1.16 1.332 2.017 2.714 2.173.3.033 1.596.033 1.896 0 1.11-.125 2.064-.727 2.493-1.571.114-.226.169-.372.22-.602.039-.167.044-.23.044-.523 0-.297-.005-.355-.045-.531-.288-1.29-1.539-2.304-3.072-2.497a6.873 6.873 0 0 0-.855-.031zm.645.937a3.283 3.283 0 0 1 1.44.514c.223.148.537.458.671.662.166.251.26.508.303.82.02.143.01.251-.043.482-.08.345-.332.705-.672.957a3.115 3.115 0 0 1-.689.348c-.382.122-.632.144-1.525.138-.582-.006-.686-.01-.853-.042-.57-.107-1.022-.334-1.35-.68-.264-.28-.385-.535-.45-.946-.03-.192.025-.509.137-.776.136-.326.488-.73.836-.963.403-.269.934-.46 1.422-.512.187-.02.586-.02.773-.002zm-5.503-11a1.653 1.653 0 0 0-.683.298C5.617.74 5.173 1.666 4.985 2.819c-.07.436-.119 1.04-.119 1.503 0 .544.064 1.24.155 1.721.02.107.031.202.023.208a8.12 8.12 0 0 1-.187.152 5.324 5.324 0 0 0-.949 1.02 5.49 5.49 0 0 0-.94 2.339 6.625 6.625 0 0 0-.023 1.357c.091.78.325 1.438.727 2.04l.13.195-.037.064c-.269.452-.498 1.105-.605 1.732-.084.496-.095.629-.095 1.294 0 .67.009.803.088 1.266.095.555.288 1.143.503 1.534.071.128.243.393.264.407.007.003-.014.067-.046.141a7.405 7.405 0 0 0-.548 1.873c-.062.417-.071.552-.071.991 0 .56.031.832.148 1.279L3.42 24h1.478l-.05-.091c-.297-.552-.325-1.575-.068-2.597.117-.472.25-.819.498-1.296l.148-.29v-.177c0-.165-.003-.184-.057-.293a.915.915 0 0 0-.194-.25 1.74 1.74 0 0 1-.385-.543c-.424-.92-.506-2.286-.208-3.451.124-.486.329-.918.544-1.154a.787.787 0 0 0 .223-.531c0-.195-.07-.355-.224-.522a3.136 3.136 0 0 1-.817-1.729c-.14-.96.114-2.005.69-2.834.563-.814 1.353-1.336 2.237-1.475.199-.033.57-.028.776.01.226.04.367.028.512-.041.179-.085.268-.19.374-.431.093-.215.165-.333.36-.576.234-.29.46-.489.822-.729.413-.27.884-.467 1.352-.561.17-.035.25-.04.569-.04.319 0 .398.005.569.04a4.07 4.07 0 0 1 1.914.997c.117.109.398.457.488.602.034.057.095.177.132.267.105.241.195.346.374.43.14.068.286.082.503.045.343-.058.607-.053.943.016 1.144.23 2.14 1.173 2.581 2.437.385 1.108.276 2.267-.296 3.153-.097.15-.193.27-.333.419-.301.322-.301.722-.001 1.053.493.539.801 1.866.708 3.036-.062.772-.26 1.463-.533 1.854a2.096 2.096 0 0 1-.224.258.916.916 0 0 0-.194.25c-.054.109-.057.128-.057.293v.178l.148.29c.248.476.38.823.498 1.295.253 1.008.231 2.01-.059 2.581a.845.845 0 0 0-.044.098c0 .006.329.009.732.009h.73l.02-.074.036-.134c.019-.076.057-.3.088-.516.029-.217.029-1.016 0-1.258-.11-.875-.295-1.57-.597-2.226-.032-.074-.053-.138-.046-.141.008-.005.057-.074.108-.152.376-.569.607-1.284.724-2.228.031-.26.031-1.378 0-1.628-.083-.645-.182-1.082-.348-1.525a6.083 6.083 0 0 0-.329-.7l-.038-.064.131-.194c.402-.604.636-1.262.727-2.04a6.625 6.625 0 0 0-.024-1.358 5.512 5.512 0 0 0-.939-2.339 5.325 5.325 0 0 0-.95-1.02 8.097 8.097 0 0 1-.186-.152.692.692 0 0 1 .023-.208c.208-1.087.201-2.443-.017-3.503-.19-.924-.535-1.658-.98-2.082-.354-.338-.716-.482-1.15-.455-.996.059-1.8 1.205-2.116 3.01a6.805 6.805 0 0 0-.097.726c0 .036-.007.066-.015.066a.96.96 0 0 1-.149-.078A4.857 4.857 0 0 0 12 3.03c-.832 0-1.687.243-2.456.698a.958.958 0 0 1-.148.078c-.008 0-.015-.03-.015-.066a6.71 6.71 0 0 0-.097-.725C8.997 1.392 8.337.319 7.46.048a2.096 2.096 0 0 0-.585-.041Zm.293 1.402c.248.197.523.759.682 1.388.03.113.06.244.069.292.007.047.026.152.041.233.067.365.098.76.102 1.24l.002.475-.12.175-.118.178h-.278c-.324 0-.646.041-.954.124l-.238.06c-.033.007-.038-.003-.057-.144a8.438 8.438 0 0 1 .016-2.323c.124-.788.413-1.501.696-1.711.067-.05.079-.049.157.013zm9.825-.012c.17.126.358.46.498.888.28.854.36 2.028.212 3.145-.019.14-.024.151-.057.144l-.238-.06a3.693 3.693 0 0 0-.954-.124h-.278l-.119-.178-.119-.175.002-.474c.004-.669.066-1.19.214-1.772.157-.623.434-1.185.68-1.382.078-.062.09-.063.159-.012z"]}, "LM Studio (local)": {"vb": "0 0 24 24", "d": ["M14.025 0c3.492 0 5.237 0 6.571.68a6.24 6.24 0 0 1 2.725 2.724C24 4.738 24 6.484 24 9.975v4.05c0 3.492 0 5.237-.68 6.571a6.24 6.24 0 0 1-2.724 2.725c-1.334.679-3.08.679-6.571.679h-4.05c-3.492 0-5.237 0-6.571-.68A6.24 6.24 0 0 1 .68 20.597C0 19.262 0 17.516 0 14.025v-4.05c0-3.492 0-5.237.68-6.571A6.23 6.23 0 0 1 3.404.68C4.738 0 6.484 0 9.975 0zM7.688 16.313a1.313 1.313 0 0 0 0 2.625h11.625a1.313 1.313 0 0 0 0-2.625zm-3-3.75a1.313 1.313 0 0 0 0 2.624h11.625a1.313 1.313 0 0 0 0-2.624zm3-3.75a1.313 1.313 0 0 0 0 2.624h11.625a1.313 1.313 0 0 0 0-2.624zm-3-3.75a1.313 1.313 0 0 0 0 2.625h11.625a1.313 1.313 0 0 0 0-2.625z"]}};
function ProvIcon({name,size=22}){if(name==='Anthropic Claude'){const rays=[];for(let i=0;i<12;i++){const a=i*Math.PI/6;rays.push(<Line key={i} x1={12+Math.cos(a)*3} y1={12+Math.sin(a)*3} x2={12+Math.cos(a)*11} y2={12+Math.sin(a)*11} stroke="#fff" strokeWidth={2.2} strokeLinecap="round"/>);}return <View style={{width:size,height:size,marginRight:10}}><Svg width={size} height={size} viewBox="0 0 24 24">{rays}</Svg></View>;}const ic=PROV_ICONS[name];if(!ic)return <View style={{width:size,height:size,marginRight:10}}/>;return <View style={{width:size,height:size,marginRight:10,alignItems:'center',justifyContent:'center'}}><Svg width={size} height={size} viewBox={ic.vb} fill="#fff">{ic.d.map((d,i)=><Path key={i} d={d} fill="#fff"/>)}</Svg></View>;}
const s=StyleSheet.create({
 root:{flex:1,backgroundColor:C.bg},
 top:{flexDirection:'row',justifyContent:'space-between',alignItems:'center',paddingHorizontal:12,paddingTop:TOP_INSET+10,paddingBottom:4},
 circle:{width:44,height:44,borderRadius:22,backgroundColor:C.card,borderWidth:1,borderColor:C.border,
  alignItems:'center',justifyContent:'center'},
 call:{width:58,height:44,flexGrow:0,flexShrink:0,alignSelf:'flex-end',borderRadius:22,backgroundColor:C.card,borderWidth:1,borderColor:C.border,
  alignItems:'center',justifyContent:'center'},
 body:{paddingHorizontal:14,paddingTop:4,paddingBottom:16},
 titleRow:{flexDirection:'row',alignItems:'baseline',marginTop:6,marginBottom:8,flexWrap:'wrap'},
 title:{color:C.text,fontSize:18,fontWeight:'700',letterSpacing:-0.2},
 sub:{color:C.muted,fontSize:12,marginLeft:8},
 card:{backgroundColor:C.card,borderWidth:1,borderColor:C.border,borderRadius:16,padding:12,marginBottom:10},
 muted:{color:C.muted,fontSize:12.5},text:{color:C.text,fontSize:13.5},
 mono:{color:C.text,fontSize:12.5,fontFamily:Platform.OS==='ios'?'Menlo':'monospace'},
 pillW:{backgroundColor:'#fff',borderRadius:20,paddingHorizontal:16,height:34,alignItems:'center',justifyContent:'center'},
 pillWText:{color:'#000',fontSize:13,fontWeight:'600'},
 pillD:{backgroundColor:C.card2,borderWidth:1,borderColor:C.border,borderRadius:20,paddingHorizontal:14,
  height:34,alignItems:'center',justifyContent:'center'},
 pillDText:{color:C.text,fontSize:13},
 field:{backgroundColor:'#141419',borderWidth:1,borderColor:'#26262e',borderRadius:16,
  paddingHorizontal:11,height:44,color:C.text,fontSize:15},
 label:{color:'#a7a7b0',fontSize:12,fontWeight:'500',marginTop:11,marginBottom:5,marginLeft:2},
 row:{flexDirection:'row',alignItems:'center'}});
function Pill({label,white,onPress,style}){return <TouchableOpacity style={[white?s.pillW:s.pillD,style]} onPress={onPress}>
 <Text style={white?s.pillWText:s.pillDText}>{label}</Text></TouchableOpacity>;}
export function parseDiagram(code){const nodes=[],edges=[];code.split('\n').forEach(l=>{l=l.trim();if(!l||/^(flowchart|graph|subgraph|end|classDef|class|style|linkStyle|click|direction)\b/i.test(l))return;const p=l.split(/-->|->/);const clean=x=>x.trim().replace(/^\w+\[(.+)\]$/,'$1').replace(/"/g,'');if(p.length>=2){const a=clean(p[0]),b=clean(p[1]);if(!nodes.includes(a))nodes.push(a);if(!nodes.includes(b))nodes.push(b);edges.push([a,b]);}});return{nodes,edges};}
export function highlightTokens(code){
 const KW=/^(const|let|var|function|return|if|else|for|while|new|class|extends|import|from|export|default|async|await|try|catch|throw|typeof|this|null|undefined|true|false|def|print|lambda|with|as|None|True|False|public|private|static|void|int|float|bool)$/;
 const re=/(\/\/[^\n]*|\/\*[\s\S]*?\*\/|#[^\n]*)|('(?:\\.|[^'\\\n])*'|"(?:\\.|[^"\\\n])*"|`(?:\\.|[^`\\])*`)|(\b\d[\d_]*(?:\.\d+)?\b)|([A-Za-z_$][\w$-]*)(\s*\()?/g;
 const out=[];let last=0,m;
 while((m=re.exec(code))){if(m.index>last)out.push({t:code.slice(last,m.index),c:'#E4E4E7'});last=re.lastIndex;
  if(m[1])out.push({t:m[1],c:'#6A737D'});else if(m[2])out.push({t:m[2],c:'#A5D6A7'});
  else if(m[3])out.push({t:m[3],c:'#F78C6C'});
  else if(m[4]){out.push({t:m[4],c:KW.test(m[4])?'#C792EA':(m[5]?'#82AAFF':(/^[A-Z]/.test(m[4])?'#FFCB6B':'#E4E4E7'))});
   if(m[5])out.push({t:m[5],c:'#E4E4E7'});}}
 if(last<code.length)out.push({t:code.slice(last),c:'#E4E4E7'});
 return out;}
export function isHtmlCode(lang,code){return /^(html|htm)$/i.test(lang||'')||/<!doctype\s+html|<html[\s>]|<body[\s>]|<div[\s>]|<script[\s>]|<style[\s>]|<canvas[\s>]|<button[\s>]|<h[1-6][\s>]/i.test(code||'');}
function Diagram({code}){
 const nodes=[],edges=[];
 code.split('\n').forEach(l=>{l=l.trim();if(!l||/^(flowchart|graph|subgraph|end|classDef|class|style|linkStyle|click|direction)\b/i.test(l))return;let label='';
  const ci=l.lastIndexOf(':');if(ci>0&&l.includes('->')){label=l.slice(ci+1).trim();l=l.slice(0,ci);}
  const p=l.split(/-->|->/);const clean=x=>x.trim().replace(/^\w+\[(.+)\]$/,'$1').replace(/"/g,'');
  if(p.length>=2){const a=clean(p[0]),b=clean(p[1]);
   if(!nodes.includes(a))nodes.push(a);if(!nodes.includes(b))nodes.push(b);edges.push([a,b,label]);}
  else{const a=clean(l);if(a&&!nodes.includes(a))nodes.push(a);}});
 const colors=['#1b1b21','#1b1b21','#1b1b21','#1b1b21','#1b1b21','#1b1b21'];
 const [tf,setTf]=useState({x:0,y:0,k:1});const tfRef=useRef({x:0,y:0,k:1,d:0});
 const pan=useRef(PanResponder.create({
  onStartShouldSetPanResponder:()=>true,onMoveShouldSetPanResponder:()=>true,
  onPanResponderGrant:()=>{tfRef.current.d=0;},
  onPanResponderMove:(e,g)=>{const ts=e.nativeEvent.touches||[];
   if(ts.length===2){const d=Math.hypot(ts[0].pageX-ts[1].pageX,ts[0].pageY-ts[1].pageY);
    if(tfRef.current.d>0)tfRef.current.k=Math.max(0.1,Math.min(10,tfRef.current.k*d/tfRef.current.d));
    tfRef.current.d=d;}
   else{tfRef.current.x+=g.dx-(tfRef.current.lx||0);tfRef.current.y+=g.dy-(tfRef.current.ly||0);}
   tfRef.current.lx=g.dx;tfRef.current.ly=g.dy;
   setTf({x:tfRef.current.x,y:tfRef.current.y,k:tfRef.current.k});},
  onPanResponderRelease:()=>{tfRef.current.lx=0;tfRef.current.ly=0;tfRef.current.d=0;},
  onPanResponderTerminate:()=>{tfRef.current.lx=0;tfRef.current.ly=0;tfRef.current.d=0;}
 })).current;
 return <View {...pan.panHandlers} style={{backgroundColor:'#0a0a0e',borderRadius:16,borderWidth:1,borderColor:C.border,
   paddingHorizontal:14,paddingVertical:14,overflow:'hidden',minHeight:120}}>
  <View style={{transform:[{translateX:tf.x},{translateY:tf.y},{scale:tf.k}]}}>
  {nodes.map((n,i)=><View key={n}>
   {i>0&&<View style={{alignItems:'center',height:26,justifyContent:'center'}}>
     <Svg width={120} height={26}><Line x1={30} y1={0} x2={30} y2={17} stroke="#8a8a95" strokeWidth={1.6}/>
      <Path d="M24 16 L36 16 L30 25 Z" fill="#8a8a95"/></Svg>
     {!!(edges.find(e=>e[1]===n)||[])[2]&&<Text style={{position:'absolute',left:'52%',color:'#fde68a',
       fontSize:11,fontWeight:'600'}}>{(edges.find(e=>e[1]===n)||[])[2]}</Text>}</View>}
   <View style={{backgroundColor:colors[i%6],borderWidth:1,borderColor:'#3a3a44',borderRadius:14,
     height:46,alignItems:'center',justifyContent:'center',paddingHorizontal:12}}>
    <Text style={{color:'#fff',fontSize:13,fontWeight:'600',textAlign:'center'}}>{n}</Text></View>
  </View>)}
  </View>
 </View>;}
function Rich({text}){
 const parts=text.split('```');
 return <View>{parts.map((p,i)=>{
  if(i%2===1){const nl=p.indexOf('\n');const lang=nl>=0?p.slice(0,nl).trim():'';
   const code=nl>=0?p.slice(nl+1):p;
   if(lang==='diagram'||lang==='mermaid'||code.includes('->'))return <Diagram key={i} code={code}/>;
   return <View key={i} style={s.card}>{isHtmlCode(lang,code)&&<Text style={{color:'#a7a7b0',fontSize:11,marginBottom:6}}>HTML</Text>}<Text style={[s.mono,{fontSize:13}]}>{highlightTokens(code.trim()).map((t,j)=><Text key={j} style={{color:t.c}}>{t.t}</Text>)}</Text></View>;}
  if(!p.trim())return null;
  const lines=p.trim().split('\n');const out=[];let plain=[];
  const flush=()=>{if(plain.length){out.push(<Text key={'p'+out.length} style={[s.text,{lineHeight:22,marginVertical:4}]}>
    {plain.join('\n').replace(/\*\*(.+?)\*\*/g,'$1').replace(/^#{1,3} /gm,'')}</Text>);plain=[];}};
  lines.forEach(l=>{const t=l.trim();
   if(t.startsWith('|')&&t.endsWith('|')){flush();
    if(!t.replace(/[|\-: ]/g,''))return;
    out.push(<View key={'t'+out.length} style={{flexDirection:'row',backgroundColor:C.card,
      borderWidth:1,borderColor:C.border,padding:10}}>
     {t.slice(1,-1).split('|').map((c,j)=><Text key={j} style={{flex:1,color:C.text,fontSize:13}}>
      {c.trim().replace(/\*\*/g,'')}</Text>)}</View>);}
   else plain.push(l);});
  flush();return <View key={i}>{out}</View>;})}</View>;}


// Context window: estimate tokens from real chat content (system+persona+
// messages+draft+attachment) vs selected model window. ~4 chars/token.
function ctxWindow(model){const m=(model||'').toLowerCase();
 if(/gemini/.test(m))return 1000000;
 if(/claude/.test(m))return 200000;
 if(/gpt-5|o3|o4/.test(m))return 400000;
 if(/grok/.test(m))return 256000;
 if(/muse|fable/.test(m))return 200000;
 if(/llama|deepseek|mistral|qwen|sonar/.test(m))return 128000;
 return 128000;}
export function ctxPct(sel,chat,draft,attach){
 let chars=(sel.persona||'').length+(sel.context||'').length+400;
 (chat.messages||[]).forEach(m=>{chars+=(m.text||'').length+16;});
 chars+=(draft||'').length;
 if(attach)chars+=(attach.text||'').length+(attach.base64?1200:0);
 const tokens=Math.ceil(chars/4);
 return {tokens,window:ctxWindow(sel.model),
  pct:Math.min(100,Math.max(0,Math.round(tokens/ctxWindow(sel.model)*1000)/10))};}

export default function App(props){
 const demo=props&&props.demo;
 const [st,setSt]=useState(()=>{if(!demo)return seed();const d=demoState();if(demo.nokey)d.agents.forEach(a=>{a.provider='';a.base='';a.apiKey='';a.model='';});return d;});
 const [view,setView]=useState(demo?demo.view:'chat');
 const [drawer,setDrawer]=useState(!!(demo&&demo.drawer));
 const [picker,setPicker]=useState(!!(demo&&demo.picker));
 const [agentPicker,setAgentPicker]=useState(!!(demo&&demo.agentPicker));const [ctxPicker,setCtxPicker]=useState(!!(demo&&demo.ctxPicker));
 const [drop,setDrop]=useState(demo?demo.drop||null:null);
 const [settingsId,setSettingsId]=useState(demo&&demo.view==='settings'?'main':null);
 const [updSt,setUpdSt]=useState(()=>demo&&demo.upd?{label:demo.upd,busy:false,ready:false}:{label:'Check for updates · v1.4.12',busy:false,ready:false});
 const [kb,setKb]=useState(false);useEffect(()=>{const a=Keyboard.addListener('keyboardDidShow',()=>setKb(true));const b=Keyboard.addListener('keyboardDidHide',()=>setKb(false));return()=>{a.remove();b.remove();};},[]);const [call,setCall]=useState(false);const [attach,setAttach]=useState(null);const [toast,setToast]=useState('');const [composerH,setComposerH]=useState(150);
 const scrollRef=useRef(null);
 useEffect(()=>{if(demo||!AsyncStorage)return;
  AsyncStorage.getItem('multi-agent-prototype-v1').then(v=>{if(v)try{const j=JSON.parse(v);(j.agents||[]).forEach(a=>{if(!a.apiKey){a.provider='';a.base='';a.model='';a.effort='Low';}if(!['Low','Medium','High','Max'].includes(a.effort))a.effort='Low';});setSt(j);}catch(e){}});},[]);
 useEffect(()=>{if(!demo&&AsyncStorage)AsyncStorage.setItem('multi-agent-prototype-v1',JSON.stringify(st));},[st]);
 const showToast=t=>{setToast(t);setTimeout(()=>setToast(''),2600);};
 const agents=st.agents,main=agents[0];
 const sel=agents.find(a=>a.id===st.selectedAgentId)||main;
 const chat=st.chats.find(c=>c.id===st.currentChatId)||st.chats[0];
 const upd=(fn)=>setSt(prev=>{const n=JSON.parse(JSON.stringify(prev));fn(n);return n;});
 const updAgent=(a,patch)=>upd(n=>{const t=n.agents.find(x=>x.id===a.id);Object.assign(t,patch);});

 async function callModel(ag,prompt,maxTokens){
  const kind=prov(ag.provider)[2];const effort=ag.effort==='Max'?'high':ag.effort.toLowerCase();
  let url,body,headers={'Content-Type':'application/json'};
  if(kind==='anthropic'){url=ag.base+'/messages';headers['x-api-key']=ag.apiKey;
   headers['anthropic-version']='2023-06-01';
   body={model:ag.model,max_tokens:maxTokens||4096,messages:[{role:'user',content:prompt}]};
   const budget={Medium:4096,High:8192,Max:16384}[ag.effort];
   if(!maxTokens&&budget)body.thinking={type:'enabled',budget_tokens:budget};}
  else if(kind==='responses'){url=ag.base+'/responses';headers.Authorization='Bearer '+ag.apiKey;
   body={model:ag.model,input:prompt,reasoning:{effort}};
   if(maxTokens)body.max_output_tokens=maxTokens;}
  else{url=ag.base+'/chat/completions';headers.Authorization='Bearer '+ag.apiKey;
   body={model:ag.model,messages:[{role:'user',content:prompt}]};
   if(maxTokens)body.max_tokens=maxTokens;
   if(['Google Gemini','OpenAI','xAI Grok','OpenRouter'].includes(ag.provider))body.reasoning_effort=effort;}
  const r=await fetch(url,{method:'POST',headers,body:JSON.stringify(body)});
  const j=await r.json().catch(()=>({}));
  if(!r.ok)throw new Error('HTTP '+r.status+' '+JSON.stringify(j).slice(0,200));
  if(kind==='anthropic')return (j.content||[]).map(c=>c.text||'').join('');
  if(kind==='responses')return j.output_text||((j.output||[]).flatMap(o=>o.content||[]).map(c=>c.text||'').join(''));
  return j.choices?.[0]?.message?.content||'';}
 async function mcpCall(srv,tool,args){
  const r=await fetch(srv.url,{method:'POST',headers:{'Content-Type':'application/json',
   Accept:'application/json, text/event-stream',...(srv.token?{Authorization:'Bearer '+srv.token}:{})},
   body:JSON.stringify({jsonrpc:'2.0',id:Date.now(),method:'tools/call',params:{name:tool,arguments:args||{}}})});
  const tx=await r.text();const line=tx.split('\n').find(l=>l.startsWith('data:'))||tx;
  return line.replace(/^data:\s*/,'').slice(0,6000);}
 async function voiceToDraft(){
  try{if(Platform.OS==='android')await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.RECORD_AUDIO);
   const txt=Native?await Native.speech():'';if(txt)upd(n=>{n.draft=txt;});}
  catch(e){showToast('Voice: '+e.message);}}
 async function startCall(){
  if(call){setCall(false);if(Native)Native.stopSpeak();return;}
  setCall(true);setView('chat');
  try{if(Platform.OS==='android')await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.RECORD_AUDIO);
   const txt=Native?await Native.speech():'';if(txt)send(txt,true);else if(!Native){setCall(false);showToast('Voice unavailable');}else if(false)send(txt,true);else setCall(false);}
  catch(e){setCall(false);showToast('Call voice: '+e.message);}}
 async function send(override,speakReply){
  const text=(override||st.draft||'').trim();if(!text)return;
  const att=attach;setAttach(null);
  const attText=att?('\n\n[Attachment: '+att.name+' · '+att.mime+' · '+att.size+' bytes]'+
    (att.text?'\n'+att.text:'')+(att.base64?'\n[image attached, base64 length '+att.base64.length+']':'')):'';
  upd(n=>{n.draft='';const c=n.chats.find(x=>x.id===(n.currentChatId||n.chats[0].id))||n.chats[0];
   c.messages.push({role:'user',text});if(c.title==='New chat')c.title=text.slice(0,36);});
  if(!sel.apiKey){upd(n=>{(n.chats.find(x=>x.id===chat.id)||n.chats[0]).messages
    .push({role:'leader',text:'API not set up. Add your API key in Settings.',model:''});});return;}
  const masked=k=>k?k.slice(0,3)+'•••'+k.slice(-2):'not set';
  const siteAccess='Access information: sections Chat/Employees/Monitor/MCP/Guide/Settings; agents: '+
   agents.map(a=>a.name+' (role '+(a.role||'-')+', provider '+(a.provider||'none')+', model '+(a.model||'none')+', effort '+(a.effort||'Low')+', key '+masked(a.apiKey)+(a.chatbot?', chatbot '+a.chatbot:'')+')').join('; ')+
   '; chats: '+st.chats.map(c=>c.title).join(', ')+'; MCP servers: '+((st.mcp||[]).map(x=>x.name+(x.enabled?' (enabled)':'')).join(', ')||'none')+
   '. Available if you choose: Employees can be used for work; diagram/table/code rendering is available in chat (diagram block lines A -> B : label, board pans all axes, zoom 10%-1000%); MCP tools when connected; creating/updating/deleting Employees is available via lines CREATE_EMPLOYEE: name | role, UPDATE_EMPLOYEE: name | role, DELETE_EMPLOYEE: name.';
  const sys=sel===main?('You are the Main Agent, the independent Leader/orchestrator of this app. '+siteAccess)
   :('You are '+sel.name+', an Employee. Leader is Main Agent. Your profile: role '+(sel.role||'-')+', provider '+(sel.provider||'none')+', model '+(sel.model||'none')+(sel.chatbot?', your chatbot '+sel.chatbot:'')+'. '+(sel.persona||'')+' '+(sel.context||'')+' '+siteAccess);
  try{let reply='';
   const team=agents.slice(1).filter(e=>e.apiKey);
   const wantsTeam=sel===main&&team.length>0&&/delegate|team|employee|parallel|split/i.test(text);
   if(wantsTeam){
    const plan=await callModel(sel,sys+'\nEmployees available: '+team.map(e=>e.name).join(', ')+'. Delegation format available: DELEGATE: <name> | <task>\n\n'+text+attText,0);
    const jobs=plan.split('\n').map(l=>l.match(/DELEGATE:\s*([^|]+)\|\s*(.+)/)).filter(Boolean)
      .map(m=>({emp:team.find(e=>e.name.toLowerCase()===m[1].trim().toLowerCase())||team[0],task:m[2]}));
    if(jobs.length){
     const outs=await Promise.all(jobs.map(async j=>{
       try{return j.emp.name+': '+await callModel(j.emp,'You are '+j.emp.name+', an Employee. Leader is Main Agent. '+(j.emp.persona||'')+' '+(j.emp.context||'')+'\n'+j.task,0);}
       catch(e){return j.emp.name+' error: '+e.message;}}));
     reply=await callModel(sel,sys+'\nUser: '+text+'\nEmployee results:\n'+outs.join('\n\n'),0);
     reply+='\n\n---\nDelegated to: '+jobs.map(j=>j.emp.name).join(', ');
    } else reply=plan;
   } else {
    const mcpTools=(st.mcp||[]).filter(x=>x.enabled&&x.tools&&x.tools.length);
    const mcpNote=mcpTools.length?('\nMCP tools available: '+mcpTools.map(x=>x.name+': '+x.tools.join(',')).join(' | ')+
      '. MCP call format available: MCP_CALL: <server> | <tool> | <json args>'):'';
    reply=await callModel(sel,sys+mcpNote+'\n\n'+text+attText,0);
    const mm=reply.match(/MCP_CALL:\s*([^|]+)\|\s*([^|]+)\|\s*(\{.*\})/s);
    if(mm){const srv=mcpTools.find(x=>x.name===mm[1].trim());
     if(srv){let args={};try{args=JSON.parse(mm[3]);}catch(e){}
      const res=await mcpCall(srv,mm[2].trim(),args);
      reply=await callModel(sel,sys+'\nMCP result from '+srv.name+'/'+mm[2].trim()+': '+res+'\nAnswer user: '+text,0);}}
   }
   reply.split('\n').forEach(l=>{let mm;
    if(mm=l.match(/CREATE_EMPLOYEE:\s*([^|]+)\|?\s*(.*)/))upd(n=>{const a=mkAgent(mm[1].trim(),mm[2].trim()||'Employee',false);n.agents.push(a);});
    else if(mm=l.match(/UPDATE_EMPLOYEE:\s*([^|]+)\|\s*(.*)/))upd(n=>{const a=n.agents.find(x=>x.name===mm[1].trim());if(a)a.role=mm[2].trim();});
    else if(mm=l.match(/DELETE_EMPLOYEE:\s*(.+)/))upd(n=>{n.agents=n.agents.filter((x,i)=>i===0||x.name!==mm[1].trim());});});
   reply=reply.replace(/^(CREATE|UPDATE|DELETE)_EMPLOYEE:.*$/gm,'').trim()||reply;
   if(!/diagram|flowchart|flow chart|architecture|draw|chart|map out|structure/i.test(text))reply=reply.replace(/```(?:diagram|mermaid)[\s\S]*?```/g,'').trim()||reply;
   if(speakReply&&Native)Native.speak(reply.replace(/[#*`]/g,'').slice(0,1200));
   upd(n=>{(n.chats.find(x=>x.id===chat.id)||n.chats[0]).messages
     .push({role:sel===main?'leader':'employee',text:reply,model:sel.model});});}
  catch(e){upd(n=>{(n.chats.find(x=>x.id===chat.id)||n.chats[0]).messages
    .push({role:'leader',text:'Error: '+e.message,model:sel.model});});}}
 async function testOne(ag){
  if(!ag.apiKey){updAgent(ag,{lastTest:'no API key'});return;}
  const t0=Date.now();
  try{await callModel(ag,'Reply with OK.',256);
   updAgent(ag,{lastTest:'OK · '+(Date.now()-t0)+' ms'});}
  catch(e){updAgent(ag,{lastTest:'Failed · '+e.message});}}

 const topBar=<View style={s.top}>
  {view==='chat'?<View style={{width:44}}/>:
   <TouchableOpacity style={s.circle} onPress={()=>view==='settings'?setView('agents'):setDrawer(true)}>
    <Icon n={view==='settings'?'back':'menu'} size={18}/></TouchableOpacity>}
  <TouchableOpacity style={s.call} onPress={startCall}>
   <View style={{transform:[{rotate:call?'135deg':'0deg'}]}}><Icon n="phone" size={18}/></View>
  </TouchableOpacity></View>;

 function Chat(){
  return <View style={{flex:1}}>
   <ScrollView showsVerticalScrollIndicator={false} ref={scrollRef} style={{flex:1}} contentContainerStyle={s.body}
     onContentSizeChange={()=>scrollRef.current&&scrollRef.current.scrollToEnd({animated:false})}>
    {chat.messages.length===0&&<View style={s.card}>
      <Text style={{color:C.text,fontSize:16,fontWeight:'700'}}>Main Agent</Text>
      <Text style={[s.muted,{marginTop:6,lineHeight:19}]}>Ask anything below. Add Employees and API keys from the drawer dot.</Text></View>}
    {chat.messages.map((m,i)=>m.role==='user'
     ?<View key={i} style={{alignItems:'flex-end',marginVertical:6}}>
       <View style={{backgroundColor:C.card2,borderWidth:1,borderColor:C.border,borderRadius:18,
         paddingHorizontal:14,paddingVertical:10,maxWidth:'85%'}}>
        <Text style={s.text}>{m.text}</Text></View></View>
     :<View key={i} style={{marginVertical:4}}>
       <Text style={{color:'#ddd',fontSize:11,fontFamily:'monospace',marginBottom:4,marginLeft:2}}>
        {(m.role==='leader'?'Leader':'Employee')+(m.model?'  ·  '+m.model:'')}</Text>
       <View style={{backgroundColor:C.card,borderWidth:1,borderColor:C.border,borderRadius:16,padding:10}}>
        <Rich text={m.text}/></View></View>)}
   </ScrollView>
   {!!attach&&<View style={{marginHorizontal:14,marginBottom:6,flexDirection:'row',alignItems:'center',
     backgroundColor:C.card2,borderWidth:1,borderColor:C.border,borderRadius:14,paddingHorizontal:12,paddingVertical:8}}>
     <Icon n="clip" size={14} color={C.green}/>
     <Text style={{color:C.text,fontSize:12.5,marginLeft:8,flex:1}}>{attach.name} · {Math.round(attach.size/1024)} KB</Text>
     <TouchableOpacity onPress={()=>setAttach(null)}><Text style={{color:C.muted}}>✕</Text></TouchableOpacity></View>}
   <View style={{paddingHorizontal:14,paddingBottom:kb?2:NAV_INSET+2,backgroundColor:'#000'}} onLayout={e=>setComposerH(e.nativeEvent.layout.height)}>
    <View style={{backgroundColor:'#242429',borderWidth:1,borderColor:'#36363f',borderRadius:16,
      paddingHorizontal:12,paddingTop:9,paddingBottom:9,minHeight:88,position:'relative',zIndex:2,
      shadowColor:'#000',shadowOffset:{width:0,height:10},shadowOpacity:0.7,shadowRadius:18,elevation:14}}>
     <View pointerEvents="none" style={{position:'absolute',top:0,left:14,right:14,height:1,
       backgroundColor:'rgba(255,255,255,0.10)',borderRadius:1}}/>
     <View style={[s.row,{alignItems:'flex-start'}]}>
      <TextInput value={st.draft} onChangeText={t=>upd(n=>{n.draft=t;})} placeholder="Ask anything"
       placeholderTextColor={C.muted} multiline returnKeyType="send" submitBehavior="submit"
       blurOnSubmit={false} autoCorrect={false}
       onSubmitEditing={()=>{if((st.draft||'').trim())send();}}
       style={{flex:1,color:C.text,fontSize:14,minHeight:44,padding:0,textAlignVertical:'top'}}/>
      <TouchableOpacity onPress={()=>setDrawer(true)} style={{width:28,height:28,alignItems:'center',justifyContent:'center'}}>
       <View style={{width:10,height:10,borderRadius:5,backgroundColor:'#4b5568',borderWidth:1,borderColor:'#7c8db0'}}/>
      </TouchableOpacity></View>
     <View style={[s.row,{justifyContent:'space-between'}]}>
      <TouchableOpacity style={{width:34,height:34,justifyContent:'center',alignItems:'center'}}
       onPress={()=>{setPicker(false);setAgentPicker(false);setCtxPicker(v=>!v);}}><Icon n="clip" size={18} color={C.muted}/></TouchableOpacity>
      <View style={s.row}>
       <TouchableOpacity style={{width:40,height:44,alignItems:'center',justifyContent:'center'}}
         onPress={voiceToDraft}><Icon n="mic" size={19} color={C.muted}/></TouchableOpacity>
       {(()=>{const cx=ctxPct(sel,chat,st.draft,attach);const R=18.5,CIRC=2*Math.PI*R;
        return <View accessibilityLabel={'Send · Context '+cx.pct+'% ('+cx.tokens+' of '+cx.window+' tokens)'}
         style={{width:40,height:40,alignItems:'center',justifyContent:'center'}}>
        <Svg width={40} height={40} style={{position:'absolute',transform:[{rotate:'-90deg'}]}}>
         <Circle cx={20} cy={20} r={R} stroke="rgba(255,255,255,0.16)" strokeWidth={2} fill="none"/>
         <Circle cx={20} cy={20} r={R} stroke="#A58AEB" strokeWidth={2} fill="none"
          strokeDasharray={CIRC} strokeDashoffset={CIRC*(1-cx.pct/100)} strokeLinecap="round"/>
        </Svg>
        <TouchableOpacity onPress={()=>send()} activeOpacity={0.75}
         style={{width:34,height:34,borderRadius:17,backgroundColor:st.draft?'#9b7be1':'#33333c',
          borderWidth:1,borderTopColor:st.draft?'#d6c6ff':'#6b6875',
          borderLeftColor:st.draft?'#bfa7f7':'#55525e',borderRightColor:st.draft?'#7c5fc4':'#2e2c34',
          borderBottomColor:st.draft?'#5e439e':'#1d1c22',
          shadowColor:'#000',shadowOffset:{width:0,height:3},shadowOpacity:0.6,shadowRadius:4,elevation:6,
          alignItems:'center',justifyContent:'center',overflow:'hidden'}}>
         <Icon n="up" size={18} color={st.draft?'#171220':'#9a97a3'} sw={2.2}/>
        </TouchableOpacity></View>;})()}</View></View></View>
    <View style={{marginHorizontal:8,marginTop:-16,backgroundColor:'#1a1a20',borderWidth:1,borderTopWidth:0,borderColor:'#2c2c34',
      borderRadius:12,zIndex:1,
      flexDirection:'row',alignItems:'center',paddingHorizontal:10,height:50,paddingTop:16,paddingBottom:4}}>
     <TouchableOpacity style={{height:25,justifyContent:'center',paddingHorizontal:4}} onPress={()=>setAgentPicker(true)}>
      <Icon n="bot" size={13} color="#a3a3ae" sw={1.65}/></TouchableOpacity>
     <TouchableOpacity style={{height:25,justifyContent:'center',paddingHorizontal:4,marginLeft:4}} onPress={()=>setDrawer(true)}>
      <Icon n="folder" size={13} color="#a3a3ae" sw={1.65}/></TouchableOpacity>
     <View style={{flex:1}}/>
     <TouchableOpacity onPress={()=>setPicker(true)} style={{flexDirection:'row',alignItems:'center',
       height:25,paddingLeft:4,paddingRight:4,marginRight:0}}>
      {sel.apiKey?<><Text style={{color:'#a3a3ae',fontSize:11,fontWeight:'400',marginRight:6}}>{sel.model}</Text>
       {sel.provider?<View style={{marginRight:-10}}><ProvIcon name={sel.provider} size={15}/></View>
        :<Icon n="spark" size={15} color={C.muted}/>}</>
       :<><Icon n="spark" size={13} color="#a3a3ae" sw={1.65}/>
        <Text style={{color:'#a3a3ae',fontSize:11,fontWeight:'400',marginLeft:6}}>Add API</Text></>}
     </TouchableOpacity></View>
   </View></View>;}
 function Employees(){
  return <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={s.body}>
   <View style={{marginTop:6,marginBottom:8}}><Text style={s.title}>Employees</Text>
    <Text style={[s.sub,{marginLeft:0,marginTop:3}]}>{agents.length>1?(agents.length-1)+' '+((agents.length-1)===1?'employee':'employees')+' under the Main Agent':'Main Agent only — add your first employee when you need one'}</Text></View>
   <View style={[s.row,{marginBottom:12}]}>
    <Text style={[s.muted,{flex:1,lineHeight:18,paddingRight:12}]}>
     Ping every agent, check chatbot links, prove delegation — result inside each card</Text>
    <Pill label="▶  Test" white style={{height:32}} onPress={()=>agents.forEach(testOne)}/></View>
   {agents.map((ag,i)=><View key={ag.id} style={[s.card,{paddingTop:11,paddingHorizontal:15,paddingBottom:10,marginBottom:8}]}>
     <View style={s.row}>{i>0&&<ProvIcon name={ag.provider} size={18}/>}
      <Text style={{color:C.text,fontSize:11,fontWeight:'600'}}>{ag.name}</Text>
      <View style={{width:8,height:8,borderRadius:4,marginLeft:7,
        backgroundColor:ag.lastTest&&ag.lastTest.startsWith('OK')?C.green:C.red}}/>
      <View style={{flex:1}}/>
      <TouchableOpacity onPress={()=>{setSettingsId(ag.id);setView('settings');}}>
       <Icon n="gear" size={21} color="#c9c9d1"/></TouchableOpacity>
      {i>0&&<TouchableOpacity accessibilityLabel={'Delete '+ag.name} style={{marginLeft:12}} onPress={()=>Alert.alert('Delete agent','Delete '+ag.name+'?',[{text:'Cancel',style:'cancel'},{text:'Delete',style:'destructive',onPress:()=>upd(n=>{n.agents=n.agents.filter(x=>x.id!==ag.id);if(n.selectedAgentId===ag.id)n.selectedAgentId='main';})}])}>
       <Icon n="trash" size={18} color="#f87171"/></TouchableOpacity>}</View>
     <Text style={[s.muted,{marginTop:3}]}>{i===0?'Leader — Main Agent':ag.role}</Text>
     <Text style={[s.mono,{marginTop:6,fontSize:12}]}>{ag.apiKey?ag.model:'Please enter your API in settings'}</Text>
     {i>0&&<View style={[s.row,{marginTop:7}]}><Icon n="link" size={13} color={C.muted}/>
       <Text style={[s.muted,{marginLeft:5}]}>{ag.chatbot||'No chatbot link'}</Text></View>}
     <Text style={{color:C.muted,fontSize:12,fontFamily:'monospace',marginTop:5}}>
      Last: {ag.lastTest}</Text>
     <View style={{height:1,backgroundColor:C.border,marginVertical:8}}/>
     <View style={[s.row,{justifyContent:'flex-end'}]}>
      <Pill label="Test" white style={{height:30}} onPress={()=>testOne(ag)}/>
      {i>0&&<Pill label="Chatbot link" style={{marginLeft:8}}
        onPress={()=>{setSettingsId(ag.id);setView('settings');}}/>}
     </View></View>)}
   <TouchableOpacity style={{backgroundColor:'#fff',borderRadius:20,height:38,alignSelf:'stretch',paddingHorizontal:18,alignItems:'center',justifyContent:'center'}}
     onPress={()=>{const e=mkAgent('Employee '+agents.length,'',false);
       upd(n=>{n.agents.push(e);});setSettingsId(e.id);setView('settings');}}>
    <Text style={{color:'#000',fontSize:13.5,fontWeight:'700'}}>+  Add employee</Text></TouchableOpacity>
  </ScrollView>;}
 function Settings(){
  const ag=agents.find(a=>a.id===settingsId)||main;const isMain=ag===main;
  const [f,setF]=useState(null);
  const cur=f&&f.id===ag.id?f:ag;const set=(k,v)=>setF({...cur,[k]:v});
  const [status,setStatus]=useState('');const [q,setQ]=useState('');
  async function loadModels(test){
   const a={...cur};setStatus(test?'Testing models (max 1:30 each)…':'Loading models…');
   try{const r=await fetch(a.base+'/models',{headers:{Authorization:'Bearer '+a.apiKey,
      ...(prov(a.provider)[2]==='anthropic'?{'x-api-key':a.apiKey,'anthropic-version':'2023-06-01'}:{})}});
    const j=await r.json();let ids=(j.data||[]).map(d=>d.id.replace(/^models\//,'')).filter(Boolean);
    if(!test){const res={...a.testResults};ids.forEach(id=>{if(!res[id])res[id]={ok:false,error:'not tested'};});
     setF({...a,testResults:res});setStatus(ids.length+' models loaded');return;}
    const res={};let idx=0;
    async function worker(){while(idx<ids.length){const mid=ids[idx++];const t0=Date.now();
      try{await callModel({...a,model:mid},'Reply with OK.',256);
       res[mid]={ok:true,ms:Date.now()-t0};}
      catch(e){res[mid]={ok:false,error:e.message};}
      setF(prev=>({...a,testResults:{...res}}));}}
    await Promise.all([0,1,2,3,4,5].map(worker));
    const ok=Object.values(res).filter(x=>x.ok).length;
    setStatus(ok+' working, '+(ids.length-ok)+' failed/timed out.');}
   catch(e){setStatus('Failed: '+e.message);}}
  const results=Object.entries(cur.testResults||{})
    .filter(([k])=>!q||k.toLowerCase().includes(q.toLowerCase()))
    .sort((a,b)=>(a[1].ms||999999)-(b[1].ms||999999)).slice(0,80);
  const F=({label,k,secure,style})=>{return <View style={style}>
    <Text style={s.label}>{label}</Text>
    <TextInput value={cur[k]||''} secureTextEntry={secure} onChangeText={v=>set(k,v)}
     placeholderTextColor={C.muted} style={s.field}/></View>;};
  return <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={[s.body,{paddingBottom:64}]} keyboardShouldPersistTaps="handled">
   <View style={s.titleRow}><Text style={[s.title,{fontSize:16}]}>{ag.name} — Settings</Text></View>
   <View style={{flexDirection:'row',gap:8}}>
    {F({label:'Name',k:'name',style:{flex:1}})}{F({label:'Role',k:'role',style:{flex:1}})}</View>
   <View style={{flexDirection:'row',gap:8}}>
    <View style={{flex:1}}><Text style={s.label}>Provider</Text>
     <TouchableOpacity ref={r=>{global.__provRef=r;}} style={[s.field,{flexDirection:'row',alignItems:'center',paddingHorizontal:14}]}
       onPress={()=>{if(global.__provRef&&global.__provRef.measureInWindow)global.__provRef.measureInWindow((x,y,w,h)=>{global.__anchor={x,y:y+h+6,w};setDrop('provider');});global.__dropCur=cur.provider;global.__dropSet=(p)=>{const m=cur.apiKey?(cur.model||p[3]):'';setF({...cur,provider:p[0],base:p[1],model:m});updAgent(ag,{provider:p[0],base:p[1],model:m});};}}>
      {cur.provider?<ProvIcon name={cur.provider} size={18}/>:null}<Text style={{flex:1,color:cur.provider?C.text:C.muted,fontSize:15}} numberOfLines={1}>{cur.provider||'Select provider'}</Text>
      <Text style={{color:C.muted,fontSize:14}}>{drop==='provider'?'⌃':'⌄'}</Text></TouchableOpacity></View>
    {F({label:'API key',k:'apiKey',secure:true,style:{flex:1}})}</View>
   <Text style={[s.muted,{marginTop:5,marginLeft:'52%'}]}>Models load below automatically.</Text>
   {F({label:'Base URL (auto-filled)',k:'base'})}
   <Text style={[s.muted,{marginTop:5}]}>Only change this if your provider uses a custom endpoint.</Text>
   <View style={{flexDirection:'row',alignItems:'flex-end',gap:8}}>
    {F({label:'Model',k:'model',style:{flex:1}})}
    <TouchableOpacity style={s.circle} onPress={()=>loadModels(false)}>
     <Icon n="refresh" size={18} color={C.text} sw={1.9}/></TouchableOpacity>
    <TouchableOpacity style={{width:44,height:44,borderRadius:22,backgroundColor:'#fff',
      alignItems:'center',justifyContent:'center'}} onPress={()=>loadModels(true)}>
     <Icon n="play" size={18} color="#000"/></TouchableOpacity></View>
   {!!status&&<Text style={{color:C.green,fontSize:13,marginTop:8}}>{status}</Text>}
   <Text style={[s.muted,{marginTop:8,lineHeight:18}]}>
    Test icon pings every model, 6 at a time · each max 1:30 · tap a model to select it.</Text>
   {results.some(([,x])=>x.ok)&&<View style={{flexDirection:'row',gap:8,marginTop:10}}>
     {[['Best overall · Best for coding',results.find(([,x])=>x.ok)],['Fastest reply',results.find(([,x])=>x.ok)]].map(([t,x])=>
      <View key={t} style={{flex:1,backgroundColor:C.card,borderWidth:1,borderColor:C.border,borderRadius:16,padding:11}}>
       <Text style={{color:C.text,fontSize:11.5,fontWeight:'600'}}>{t}</Text>
       <Text style={{color:C.muted,fontSize:11,fontFamily:'monospace',marginTop:3}}>{x[0]}</Text>
       <Text style={{color:C.green,fontSize:11,fontFamily:'monospace'}}>{x[1].ms} ms</Text></View>)}
    </View>}
   <View style={{flexDirection:'row',gap:8,marginTop:12,alignItems:'center'}}>
    <TextInput value={q} onChangeText={setQ} placeholder="Search models" placeholderTextColor={C.muted}
     style={[s.field,{flex:1,height:40}]}/>
    <TouchableOpacity onPress={()=>{global.__anchor={x:W-16-180,y:TOP_INSET+220,w:180};global.__dropCur=q||'Working';global.__dropSet=(v)=>setQ(v==='Working'?'':v);setDrop('filter');}}
     style={{width:44,height:44,borderRadius:22,backgroundColor:'#fff',alignItems:'center',justifyContent:'center'}}>
     <Icon n="filter" size={18} color="#000"/></TouchableOpacity>
    <View style={{width:44,height:44,borderRadius:22,backgroundColor:'#fff',alignItems:'center',justifyContent:'center'}}>
     <Icon n="check" size={18} color="#000" sw={2.4}/></View></View>
   {results.map(([mid,r])=><TouchableOpacity key={mid} onPress={()=>set('model',mid)}
     style={{backgroundColor:C.card,borderWidth:1,borderColor:C.border,borderRadius:14,
       padding:11,marginTop:6}}>
     <View style={{flexDirection:'row',alignItems:'center'}}><View style={{flex:1}}>
      <Text style={{color:r.ok?C.text:C.muted,fontSize:13,fontFamily:'monospace'}} numberOfLines={1}>{mid}</Text>
      {!!(r.ok||r.error)&&<Text style={{color:r.ok?C.green:C.red,fontSize:11,fontFamily:'monospace',marginTop:2}}>{r.ok?r.ms+' ms':r.error}</Text>}</View>
      {cur.model===mid&&<View style={{width:22,height:22,borderRadius:11,backgroundColor:'#fff',alignItems:'center',justifyContent:'center'}}><Icon n="check" size={12} color="#000" sw={2.4}/></View>}</View></TouchableOpacity>)}
   <Text style={s.label}>Thinking effort · {(cur.effort||'Low').toUpperCase()}</Text>
   {(()=>{const EFF=['Low','Medium','High','Max'];const idx=Math.max(0,EFF.indexOf(cur.effort||'Low'));
     const setFromX=(px,w)=>{if(!w||global.__sEffX==null)return;const r=Math.max(0,Math.min(1,((px-global.__sEffX)-10)/(w-20)));
       const e=EFF[Math.round(r*3)];if(e!==cur.effort){set('effort',e);updAgent(ag,{effort:e});}};
     const pan=PanResponder.create({onStartShouldSetPanResponder:()=>true,onMoveShouldSetPanResponder:()=>true,
       onPanResponderGrant:e=>setFromX(e.nativeEvent.pageX,global.__sEffW),
       onPanResponderMove:e=>setFromX(e.nativeEvent.pageX,global.__sEffW)});
     return <View {...pan.panHandlers} ref={r=>{global.__sEffRef=r;}}
       onLayout={e=>{global.__sEffW=e.nativeEvent.layout.width;if(global.__sEffRef&&global.__sEffRef.measureInWindow)global.__sEffRef.measureInWindow(x=>{global.__sEffX=x;});}}
       accessibilityLabel={'Thinking effort '+(cur.effort||'Low')}
       style={{height:24,justifyContent:'center',paddingHorizontal:10,marginBottom:6}}>
      <View style={{height:4,borderRadius:999,backgroundColor:'#3F3F46'}}>
       <View style={{height:4,borderRadius:999,backgroundColor:'#fff',width:(idx/3*100)+'%'}}/></View>
      <View style={{position:'absolute',left:(idx/3*100)+'%',marginLeft:idx===0?0:idx===3?-20:-10,width:20,height:20,borderRadius:10,backgroundColor:'#fff',borderWidth:2,borderColor:'#27272A'}}/>
     </View>;})()}
   {!isMain&&<>{F({label:'Persona',k:'persona'})}{F({label:'Context',k:'context'})}
     {F({label:'Own chatbot link',k:'chatbot'})}</>}
   <View style={{flexDirection:'row',gap:10,marginTop:22,marginBottom:10}}>
    {!isMain&&<Pill label="Remove" onPress={()=>{upd(n=>{n.agents=n.agents.filter(x=>x.id!==ag.id);});
      setView('agents');}}/>}
    <TouchableOpacity style={[s.pillD,{flex:1,height:40,borderRadius:20}]} onPress={()=>setView('agents')}>
     <Text style={[s.pillDText,{fontSize:13,fontWeight:'600'}]}>Cancel</Text></TouchableOpacity>
    <TouchableOpacity style={{flex:1.4,height:40,borderRadius:20,backgroundColor:'#fff',
      alignItems:'center',justifyContent:'center'}}
      onPress={()=>{updAgent(ag,isMain?{...cur,persona:'',chatbot:''}:cur);
        showToast('Saved');setView('agents');}}>
     <Text style={{color:'#000',fontSize:13,fontWeight:'700'}}>✓  Save agent</Text></TouchableOpacity>
   </View></ScrollView>;}
 function Monitor(){
  const stats=st.stats||{};let calls=0,ok=0,tok=0,tasks=0,done=0,ready=0;
  agents.forEach(a=>{if(a.lastTest&&a.lastTest.startsWith('OK'))ready++;const x=stats[a.id]||{};
   calls+=x.calls||0;ok+=x.ok||0;tok+=x.tokens||0;tasks+=x.assigned||0;done+=x.done||0;});
  const tiles=[['AGENTS READY',ready+' / '+agents.length],
   ['API CALLS',calls+' · '+(calls?Math.round(ok*100/calls):0)+'% ok'],
   ['TOKENS BURNED',tok+' ('+tok+' in · 0 out)'],['TASKS BY MAIN',tasks+' assigned · '+done+' done']];
  return <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={s.body}>
   <View style={s.titleRow}><Text style={s.title}>Monitor</Text></View>
   <View style={{backgroundColor:C.card,borderWidth:1,borderColor:C.border,borderRadius:14,
     paddingHorizontal:12,paddingVertical:9,flexDirection:'row',justifyContent:'space-between',marginBottom:10}}>
    <Text style={[s.muted,{flex:1}]}>Delegation Status</Text>
    <Text style={{color:C.text,fontSize:12,fontFamily:'monospace'}}>
     Leader coordinating {agents.length-1} employee</Text></View>
   {[0,2].map(i=><View key={i} style={{flexDirection:'row',gap:10,marginBottom:10}}>
     {tiles.slice(i,i+2).map(t=><View key={t[0]} style={{flex:1,backgroundColor:C.card,
       borderWidth:1,borderColor:C.border,borderRadius:14,paddingVertical:10,paddingHorizontal:12}}>
       <Text style={{color:C.muted,fontSize:10,fontWeight:'700',letterSpacing:0.5}}>{t[0]}</Text>
       <Text style={{color:C.text,fontSize:13.5,fontWeight:'600',marginTop:2}}>{t[1]}</Text></View>)}
    </View>)}
   <View style={{flexDirection:'row',gap:6,marginBottom:12}}>
    {[['You','ask'],['Main',tasks+' assigned'],['Employees',tasks+' tasks'],['Result',done+' done']]
     .map(x=><View key={x[0]} style={{flex:1,backgroundColor:C.card2,borderWidth:1,borderColor:C.border,
       borderRadius:12,paddingVertical:7,paddingHorizontal:4,alignItems:'center'}}>
       <Text style={{color:C.text,fontSize:11.5,fontWeight:'600'}}>{x[0]}</Text>
       <Text style={{color:C.muted,fontSize:11}}>{x[1]}</Text></View>)}</View>
   {calls===0&&<Text style={[s.muted,{lineHeight:19,marginBottom:12}]}>
     No work tracked yet. Chat with the Main Agent or run Test in Employees — calls, tokens, tasks and efficiency will appear here from real use.</Text>}
   {agents.map((ag,i)=><View key={ag.id} style={s.card}>
     <View style={s.row}><ProvIcon name={ag.provider} size={18}/>
      <Text style={{color:C.text,fontSize:15,fontWeight:'700'}}>{ag.name}</Text>
      <View style={{width:8,height:8,borderRadius:4,marginLeft:7,backgroundColor:ag.lastTest&&ag.lastTest.startsWith('OK')?C.green:C.red}}/></View>
     <Text style={[s.muted,{marginTop:2,marginLeft:24}]}>{i===0?'Leader — Main Agent':ag.role}{ag.apiKey&&ag.model?' · '+ag.model:''}</Text>
     <Text style={[s.text,{marginTop:8}]}>{ag.apiKey?'Configured — not verified yet':'Not configured'}</Text>
     {[['Efficiency','no calls yet'],['Tokens','0 burned'],['Model tests','not tested']].map(r=>
      <View key={r[0]} style={[s.row,{marginTop:7}]}><Text style={[s.muted,{width:74}]}>{r[0]}</Text>
       <View style={{flex:1,height:6,borderRadius:3,backgroundColor:'#26262e',marginRight:10}}/>
       <Text style={{color:C.muted,fontSize:11.5,fontFamily:'monospace'}}>{r[1]}</Text></View>)}
     <View style={{height:1,backgroundColor:C.border,marginVertical:10}}/>
     <View style={{flexDirection:'row',flexWrap:'wrap'}}>
      {[['0','calls'],['—','avg reply'],['0','assigned'],['0','team done'],['0','tok in'],['0','tok out'],['0','chatbot'],['0','self']].map(x=>
       <View key={x[1]} style={{width:'25%',marginBottom:6}}>
        <Text style={{color:C.text,fontSize:12.5,fontWeight:'700',fontFamily:'monospace'}}>{x[0]}</Text>
        <Text style={{color:C.muted,fontSize:10.5}}>{x[1]}</Text></View>)}</View>
    </View>)}
  </ScrollView>;}
 function Mcp(){
  const [name,setName]=useState('');const [url,setUrl]=useState('');const [token,setToken]=useState('');
  const presets=[['Code · GitHub','https://api.githubcopilot.com/mcp/'],
   ['Browser · Browser / Playwright remote','https://example.com/mcp'],
   ['Database · Database remote','https://example.com/mcp'],
   ['Files · Filesystem remote','https://example.com/mcp'],
   ['Search · Web search','https://example.com/mcp'],['Custom · Custom HTTP/SSE','']];
  async function test(srv){
   const rpc=async(method,params)=>{const r=await fetch(srv.url,{method:'POST',
     headers:{'Content-Type':'application/json',Accept:'application/json, text/event-stream',
       ...(srv.token?{Authorization:'Bearer '+srv.token}:{})},
     body:JSON.stringify({jsonrpc:'2.0',id:1,method,params})});
    const t=await r.text();const line=t.split('\n').find(l=>l.startsWith('data:'))||t;
    return JSON.parse(line.replace(/^data:\s*/,''));};
   try{await rpc('initialize',{protocolVersion:'2025-03-26',capabilities:{},
      clientInfo:{name:'multi-agent',version:'1.4.0'}});
    const j=await rpc('tools/list',{});
    const tools=(j.result?.tools||[]).map(t=>t.name);
    upd(n=>{const t=n.mcp.find(x=>x.id===srv.id);if(t)t.tools=tools;});
    showToast('MCP connected · '+tools.length+' tools');}
   catch(e){showToast('MCP failed: '+e.message);}}
  return <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={s.body}>
   <View style={s.titleRow}><Text style={s.title}>MCP</Text><Text style={s.sub}>Any MCP server</Text></View>
   <Text style={[s.muted,{lineHeight:19,marginBottom:12}]}>
    Streamable HTTP + SSE remote MCP: tools, resources, prompts. Custom headers / Bearer / OAuth token paste. Enabled tools (with schemas) go to Main and Employees. Saved only in this app; secrets masked. CORS: server must allow this origin, else use a bridge/host.</Text>
   <View style={s.card}><Text style={{color:C.text,fontSize:14.5,fontWeight:'700',marginBottom:10}}>Presets</Text>
    <View style={{flexDirection:'row',flexWrap:'wrap',gap:8}}>
     {presets.map(p=><TouchableOpacity key={p[0]} onPress={()=>{setName(p[0]);setUrl(p[1]);}}
       style={{backgroundColor:'#000',borderWidth:1,borderColor:C.border,borderRadius:18,
         paddingHorizontal:12,paddingVertical:8}}>
       <Text style={{color:C.text,fontSize:12}}>{p[0]}</Text></TouchableOpacity>)}</View>
    <Text style={[s.muted,{lineHeight:18,marginTop:10}]}>
     Templates only — tap fills the form; replace example URL / add token, then Test. Local stdio servers (command/args) cannot run in app; save config + set a bridge URL (your always-on host running the stdio server).</Text></View>
   <View style={s.card}>
    <View style={s.row}><Text style={{color:C.text,fontSize:14.5,fontWeight:'700'}}>Study Lab Board</Text>
     <View style={{width:8,height:8,borderRadius:4,marginLeft:7,backgroundColor:C.red}}/></View>
    <Text style={[s.muted,{marginTop:4}]}>Optional preset — Excalidraw board connector.</Text>
    <Text style={[s.muted,{marginTop:6}]}>Not connected. Board: Connect Kaju → share link, paste here.</Text>
    <Text style={s.label}>One-time connect link</Text>
    <TextInput placeholder="Paste board connect link" placeholderTextColor={C.muted} style={s.field}/>
    <Text style={s.label}>Surface</Text>
    <View style={[s.field,{justifyContent:'center'}]}><Text style={s.text}>Web board</Text></View>
    <Pill label="Connect board" white style={{alignSelf:'flex-start',marginTop:14}}
      onPress={()=>showToast('Board claim not in RN build yet')}/></View>
   <View style={s.card}><Text style={{color:C.text,fontSize:14.5,fontWeight:'700'}}>Add MCP server</Text>
    <Text style={s.label}>Name</Text>
    <TextInput value={name} onChangeText={setName} style={s.field} placeholderTextColor={C.muted}/>
    <Text style={s.label}>URL</Text>
    <TextInput value={url} onChangeText={setUrl} placeholder="https://…/mcp" style={s.field} placeholderTextColor={C.muted}/>
    <Text style={s.label}>Token</Text>
    <TextInput value={token} onChangeText={setToken} secureTextEntry style={s.field} placeholderTextColor={C.muted}/>
    <Pill label="Add server" white style={{alignSelf:'flex-start',marginTop:14}}
      onPress={()=>upd(n=>{n.mcp.push({id:id(),name,url,token,enabled:true,tools:[]});})}/></View>
   {st.mcp.map(srv=><View key={srv.id} style={s.card}>
     <Text style={{color:C.text,fontSize:16,fontWeight:'700'}}>{srv.name}</Text>
     <Text style={s.muted}>{srv.url}</Text>
     <Text style={[s.text,{marginVertical:8,fontSize:13}]}>
      {srv.tools&&srv.tools.length?srv.tools.length+' tools: '+srv.tools.slice(0,12).join(', '):'Not tested yet'}</Text>
     <View style={{flexDirection:'row',gap:8}}>
      <Pill label="Test" white onPress={()=>test(srv)}/>
      <Pill label="Delete" onPress={()=>upd(n=>{n.mcp=n.mcp.filter(x=>x.id!==srv.id);})}/></View>
    </View>)}
  </ScrollView>;}
 function Guide(){
  const steps=['On Employees, tap Add employee or Open an existing employee.',
   'Tap the card gear icon to open the Employee Settings Sheet.',
   'Choose a Provider and paste your API key.',
   'Use Search models and the Selected model grouped dropdown.',
   'Tap Load Models, then Test All Models (live elapsed / 1:30 timer).',
   'Check Working/Failed counts, pass times, and failed reasons (Timeout, 404, 429, 503).',
   'Review the highlights (Best overall, Best coding, Fastest) and the one Filter button — fastest first, tap a model to select it.',
   'Run individual Test and Chatbot link checks on Employees, then ask the Leader in Chat.',
   'Main Agent has no chatbot link and no persona — it leads, creates Employees and delegates.',
   'Add any MCP server in MCP; enabled tools go to Main and Employees.'];
  return <ScrollView showsVerticalScrollIndicator={false} contentContainerStyle={s.body}><View style={s.card}>
   <Text style={{color:C.text,fontSize:16,fontWeight:'700',marginBottom:18}}>A-to-Z Setup Instructions</Text>
   {steps.map((t,i)=><View key={i} style={{flexDirection:'row',marginBottom:38}}>
     <View style={{width:26,height:26,borderRadius:13,backgroundColor:'#fff',
       alignItems:'center',justifyContent:'center',marginRight:14}}>
      <Text style={{color:'#000',fontSize:13,fontWeight:'700'}}>{i+1}</Text></View>
     <Text style={{flex:1,color:C.text,fontSize:13.5,lineHeight:19}}>{t}</Text></View>)}
  </View></ScrollView>;}

 const nav=[['chat','Chat','chat'],['users','Employees','agents'],['activity','Monitor','monitor'],
  ['plug','MCP','mcp'],['book','Guide','guide']];
 const models=[];if(sel.apiKey&&sel.model)models.push(sel.model);
 (sel.apiKey?sel.addedModels||[]:[]).forEach(m=>{if(!models.includes(m))models.push(m);});
 Object.entries(sel.testResults||{}).filter(([,r])=>r.ok)
  .sort((a,b)=>(a[1].ms||9e9)-(b[1].ms||9e9)).forEach(([m])=>{
   if(!models.includes(m)&&models.length<40)models.push(m);});
 return <KeyboardAvoidingView style={s.root} behavior={Platform.OS==='ios'?'padding':'height'} keyboardVerticalOffset={0}><StatusBar barStyle="light-content" backgroundColor="transparent" translucent/>{topBar}
  {view==='chat'?Chat():view==='agents'?<Employees/>:view==='monitor'?<Monitor/>
   :view==='mcp'?<Mcp/>:view==='guide'?<Guide/>:<Settings/>}
  {drawer&&<View style={{position:'absolute',top:0,left:0,right:0,bottom:0,height:'100%',flexDirection:'row'}}>
    <View style={{width:Math.min(320,W*0.88),backgroundColor:'#050507',borderRightWidth:1,borderColor:'#27272a',borderTopRightRadius:24,borderBottomRightRadius:24,paddingHorizontal:14,paddingTop:TOP_INSET+18,paddingBottom:18}}>
     <Text style={{color:C.text,fontSize:18,fontWeight:'700',marginLeft:8,marginTop:2}}>Multi Agent</Text>
     <Text style={{color:C.muted,fontSize:10.5,fontWeight:'600',letterSpacing:1,marginTop:2,marginBottom:14,marginLeft:8}}>PROTOTYPE</Text>
     {nav.map(([ic,label,v])=><TouchableOpacity key={v}
       onPress={()=>{setView(v);setDrawer(false);}}
       style={{flexDirection:'row',alignItems:'center',height:48,borderRadius:16,paddingHorizontal:12,
         backgroundColor:view===v?C.card2:'transparent',marginBottom:2}}>
       <Icon n={ic} size={19} color={view===v?C.text:C.muted}/>
       <Text style={{color:view===v?C.text:C.muted,fontSize:14.5,fontWeight:'600',marginLeft:11}}>{label}</Text>
      </TouchableOpacity>)}
     <Text style={{color:C.muted,fontSize:11,fontWeight:'700',letterSpacing:1,marginTop:18,marginBottom:8}}>CHATS</Text>
     <TouchableOpacity style={{backgroundColor:C.card2,borderWidth:1,borderColor:C.border,borderRadius:16,
       height:46,justifyContent:'center',paddingHorizontal:14}}
       onPress={()=>{const c={id:id(),title:'New chat',messages:[]};
         upd(n=>{n.chats.push(c);n.currentChatId=c.id;});setView('chat');setDrawer(false);}}>
      <Text style={{color:C.text,fontSize:12.5,fontWeight:'600'}}>+  New chat</Text></TouchableOpacity>
     {st.chats.map(c=><TouchableOpacity key={c.id} style={{padding:12}}
       onPress={()=>{upd(n=>{n.currentChatId=c.id;});setView('chat');setDrawer(false);}}>
       <Text style={s.muted}>{c.title}</Text></TouchableOpacity>)}
     <View style={{flex:1}}/>
     <View style={{height:1,backgroundColor:C.border,marginBottom:14}}/>
     <Text style={{color:C.muted,fontSize:11,fontWeight:'700',letterSpacing:1,marginBottom:8}}>SETTINGS</Text>
     <TouchableOpacity style={{backgroundColor:'#18181f',borderWidth:1,borderColor:C.border,borderRadius:16,
       minHeight:46,flexDirection:'row',alignItems:'center',paddingHorizontal:13,marginTop:8}}
       onPress={async()=>{if(updSt.busy)return;
        if(updSt.ready){setUpdSt(u=>({...u,busy:true,label:'Opening installer…'}));
         try{await Native.installUpdate();setUpdSt(u=>({...u,busy:false,label:'Install prompt opened'}));}
         catch(e){setUpdSt(u=>({...u,busy:false,label:e.message}));}return;}
        setUpdSt(u=>({...u,busy:true,label:'Checking for updates…'}));
        try{const r=await fetch('https://multi-agent-prototype.vercel.app/app-update/version.json?t='+Date.now());
         const j=await r.json();
         if(j.versionCode>35&&j.directApkUrl){
          if(!Native||!Native.downloadUpdate)throw new Error('In-app download unavailable in this build');
          setUpdSt(u=>({...u,label:'Downloading v'+j.versionName+' · 0%'}));
          const sub=DeviceEventEmitter.addListener('MultiAgentUpdateProgress',pct=>
           setUpdSt(u=>({...u,label:'Downloading v'+j.versionName+' · '+pct+'%'})));
          try{await Native.downloadUpdate(j.directApkUrl);}finally{sub.remove();}
          setUpdSt(u=>({...u,ready:true,label:'Downloaded v'+j.versionName+' · installing…'}));
          try{await Native.installUpdate();
           setUpdSt(u=>({...u,busy:false,label:'Install prompt opened'}));}
          catch(e){setUpdSt(u=>({...u,busy:false,label:e.message}));}}
         else setUpdSt(u=>({...u,busy:false,label:'Up to date ✓ v1.4.12'}));}
        catch(e){setUpdSt(u=>({...u,busy:false,label:'Update failed: '+e.message}));}}}>
      <Icon n="refresh" size={16}/><Text style={{color:C.text,fontSize:12.5,fontWeight:'600',marginLeft:6,flex:1}} numberOfLines={1}>{updSt.label}</Text></TouchableOpacity>
     <TouchableOpacity style={{backgroundColor:'#18181f',borderWidth:1,borderColor:C.border,borderRadius:16,
       minHeight:46,flexDirection:'row',alignItems:'center',paddingHorizontal:13,marginTop:8}}
       onPress={()=>{setSt(seed());setDrawer(false);setView('chat');}}>
      <Icon n="trash" size={16}/><Text style={{color:C.text,fontSize:12.5,fontWeight:'600',marginLeft:6}}>
       Clear saved data</Text></TouchableOpacity>
    </View>
    <TouchableOpacity style={{flex:1,backgroundColor:'rgba(0,0,0,0.55)'}} onPress={()=>setDrawer(false)}/>
   </View>}
  {(picker||agentPicker)&&<TouchableOpacity style={{position:'absolute',top:0,left:0,right:0,bottom:0}}
    activeOpacity={1} onPress={()=>{setPicker(false);setAgentPicker(false);}}/>}
  {picker&&<View style={{position:'absolute',right:14,bottom:composerH+12,width:Math.min(280,W-32),shadowColor:'#000',shadowOffset:{width:0,height:10},shadowOpacity:0.6,shadowRadius:16,elevation:12,
     backgroundColor:C.picker,borderWidth:1,borderColor:C.border,borderRadius:16,padding:6}}>
    <Text style={{color:C.muted,fontSize:10,fontWeight:'700',letterSpacing:0.6,marginBottom:2,paddingHorizontal:10,paddingTop:6}} numberOfLines={1}>
     {(sel.name+(sel.provider?' · '+sel.provider:'')+' — YOUR MODELS').toUpperCase()}</Text>
    <ScrollView showsVerticalScrollIndicator={false} style={{maxHeight:300}} nestedScrollEnabled>
     {models.length===0&&<Text style={s.muted}>Please enter your API in settings</Text>}
     {models.map(mid=>{const active=mid===sel.model;
       return <TouchableOpacity key={mid}
        onPress={()=>{updAgent(sel,{model:mid});setPicker(false);
          showToast('Model selected: '+mid+' ('+sel.name+')');}}
        style={{flexDirection:'row',alignItems:'center',borderRadius:10,paddingHorizontal:10,
          paddingVertical:7,paddingRight:4,backgroundColor:active?'#2c2c34':'transparent'}}>
        <View style={{flex:1}}><Text style={{color:C.text,fontSize:14}} numberOfLines={1}>{mid}</Text>
         <Text style={{color:C.muted,fontSize:11}}>{active?'Speed':'Added by you'}</Text></View>
        {active&&<View style={{width:22,height:22,borderRadius:11,backgroundColor:'#fff',
          alignItems:'center',justifyContent:'center'}}><Icon n="check" size={12} color="#000" sw={2.4}/></View>}
       </TouchableOpacity>;})}
    </ScrollView>
    <Pill label="+ Add models" style={{alignSelf:'flex-start',marginTop:4,height:24,paddingHorizontal:10}}
      onPress={()=>{setPicker(false);setSettingsId(sel.id);setView('settings');}}/>
    <Text style={{color:C.muted,fontSize:11,fontWeight:'700',letterSpacing:0.6,marginTop:6,paddingHorizontal:10}}>
     THINKING EFFORT · {sel.effort.toUpperCase()}</Text>
    {(()=>{const EFF=['Low','Medium','High','Max'];const idx=Math.max(0,EFF.indexOf(sel.effort));
     const setFromX=(px,w)=>{if(!w||global.__sliderX==null)return;const x=px-global.__sliderX;const r=Math.max(0,Math.min(1,(x-10)/(w-20)));
       const e=EFF[Math.round(r*3)];if(e!==sel.effort)updAgent(sel,{effort:e});};
     const pan=PanResponder.create({onStartShouldSetPanResponder:()=>true,
       onMoveShouldSetPanResponder:()=>true,
       onPanResponderGrant:e=>setFromX(e.nativeEvent.pageX,global.__sliderW),
       onPanResponderMove:e=>setFromX(e.nativeEvent.pageX,global.__sliderW)});
     return <View {...pan.panHandlers} ref={r=>{global.__sliderRef=r;}} onLayout={e=>{global.__sliderW=e.nativeEvent.layout.width;if(global.__sliderRef&&global.__sliderRef.measureInWindow)global.__sliderRef.measureInWindow(x=>{global.__sliderX=x;});}}
       accessibilityLabel={'Thinking effort '+sel.effort}
       style={{marginTop:2,height:24,justifyContent:'center',paddingHorizontal:10}}>
      <View style={{height:4,borderRadius:999,backgroundColor:'#3F3F46'}}>
       <View style={{height:4,borderRadius:999,backgroundColor:'#fff',width:(idx/3*100)+'%'}}/></View>
      <View style={{position:'absolute',left:(idx/3*100)+'%',marginLeft:idx===0?0:idx===3?-20:-10,
        width:20,height:20,borderRadius:10,backgroundColor:'#fff',borderWidth:2,borderColor:'#27272A',
        shadowColor:'#000',shadowOffset:{width:0,height:2},shadowOpacity:0.55,shadowRadius:4,elevation:4}}/>
     </View>;})()}
   </View>}
  {agentPicker&&<View style={{position:'absolute',left:14,bottom:composerH+12,width:Math.min(240,W-24),shadowColor:'#000',shadowOffset:{width:0,height:10},shadowOpacity:0.6,shadowRadius:16,elevation:12,
     backgroundColor:C.picker,borderWidth:1,borderColor:C.border,borderRadius:16,padding:8}}>
    <Text style={{color:C.muted,fontSize:10,fontWeight:'700',letterSpacing:0.6,marginBottom:8}}>TALK TO</Text>
    <ScrollView showsVerticalScrollIndicator={false} style={{maxHeight:300}} nestedScrollEnabled>
    {agents.map((ag,i)=><TouchableOpacity key={ag.id}
      onPress={()=>{upd(n=>{n.selectedAgentId=ag.id;});setAgentPicker(false);}}
      style={{flexDirection:'row',alignItems:'center',borderRadius:11,paddingHorizontal:11,minHeight:48,
        backgroundColor:ag===sel?'#2c2c34':'transparent'}}>
      <Icon n={i===0?'cpu':'spark'} size={16}/>
      <Text style={{color:C.text,fontSize:13,marginLeft:8,flex:1}} numberOfLines={1}>{ag.name}{ag.apiKey?' · '+ag.model:''}</Text>
     </TouchableOpacity>)}
    </ScrollView>
   </View>}
  {ctxPicker&&<View style={{position:'absolute',left:14,bottom:composerH+12,width:Math.min(240,W-24),backgroundColor:C.picker,borderWidth:1,borderColor:C.border,borderRadius:16,padding:8,shadowColor:'#000',shadowOffset:{width:0,height:10},shadowOpacity:0.6,shadowRadius:16,elevation:12}}>
    <Text style={{color:C.muted,fontSize:10,fontWeight:'700',letterSpacing:0.6,marginBottom:8}}>CONTEXT</Text>
    {[['Attach file',async()=>{setCtxPicker(false);try{const f=Native?await Native.pickFile():(()=>{throw new Error('picker unavailable')})();setAttach(f);showToast('Attached '+f.name);}catch(e){if(!/cancel/.test(e.message))showToast('Attach: '+e.message);}}],['Refine prompt',()=>{setCtxPicker(false);showToast((st.draft||'').trim()?'Refining…':'Type something first');}],['Slash commands',()=>{setCtxPicker(false);upd(n=>{n.draft=(n.draft||'')+'/';});}]].map(([l,fn])=>(
    <TouchableOpacity key={l} onPress={fn} style={{flexDirection:'row',alignItems:'center',borderRadius:11,paddingHorizontal:11,minHeight:48}}>
      <Text style={{color:C.text,fontSize:13,flex:1}}>{l}</Text></TouchableOpacity>))}
   </View>}
  {drop&&<View style={{position:'absolute',top:0,left:0,right:0,bottom:0,height:'100%'}}>
    <TouchableOpacity style={{flex:1,backgroundColor:'transparent'}} activeOpacity={1} onPress={()=>setDrop(null)}/>
    <View style={{position:'absolute',left:global.__anchor?global.__anchor.x:14,
      top:(global.__anchor?global.__anchor.y:TOP_INSET+200),
      width:global.__anchor?global.__anchor.w:W-28,backgroundColor:'#101014',
      borderWidth:1,borderColor:'#26262e',borderRadius:16,padding:6,
      maxHeight:340,shadowColor:'#000',shadowOffset:{width:0,height:10},
      shadowOpacity:0.6,shadowRadius:16,elevation:12}}>
     <ScrollView showsVerticalScrollIndicator={false} key={drop} style={{flexShrink:1}} nestedScrollEnabled
       showsVerticalScrollIndicator={true} contentContainerStyle={{paddingBottom:4}}>
      {(drop==='provider'?PROVIDERS:drop==='effort'?['Low','Medium','High','Max']
        :['Working','Failed','Timeout','404','429','503','By use']).map((o)=>{
        const label=Array.isArray(o)?o[0]:o;const active=label===global.__dropCur;
        return <TouchableOpacity key={label} activeOpacity={0.7}
          onPress={()=>{global.__dropCur=label;if(global.__dropSet)global.__dropSet(o);setDrop(null);}}
          style={{flexDirection:'row',alignItems:'center',height:44,borderRadius:11,
            paddingHorizontal:10,paddingVertical:0,backgroundColor:active?'#1c1c22':'transparent'}}>
          {drop==='provider'&&<ProvIcon name={label} size={20}/>}
          <Text style={{flex:1,color:C.text,fontSize:14,fontWeight:active?'600':'400'}} numberOfLines={1}>{label}</Text>
          {active&&<View style={{width:22,height:22,borderRadius:11,backgroundColor:'#fff',
            alignItems:'center',justifyContent:'center'}}><Icon n="check" size={12} color="#000" sw={2.4}/></View>}
         </TouchableOpacity>;})}
     </ScrollView></View></View>}
  {!!toast&&<View style={{position:'absolute',bottom:view==='chat'?composerH+16:32,alignSelf:'center',
     backgroundColor:C.card2,borderWidth:1,borderColor:C.border,borderRadius:24,
     paddingHorizontal:16,paddingVertical:10}}>
    <Text style={{color:C.text,fontSize:13}}>{toast}</Text></View>}
 </KeyboardAvoidingView>;}
function demoState(){
 const m={id:'main',name:'Main Agent',role:'Leader',provider:'OpenRouter',
  base:'https://openrouter.ai/api/v1',apiKey:'x',model:'model-3',effort:'Low',persona:'',
  context:'',chatbot:'',addedModels:['fable-5.1','model-1','model-2','model-3','model-4',
   'model-5','model-6','model-7','model-8'],testResults:{},lastTest:'not tested yet'};
 const e={...m,id:'emp1',name:'Employee 1',role:'Coder',provider:'Google Gemini',
  model:'gemini-2.5-pro',addedModels:[]};
 return{agents:[m,e],selectedAgentId:'main',
  chats:[{id:'c1',title:'New chat',messages:[{role:'leader',model:'fable-5.1',
   text:'Hi\n```diagram\nYou -> Main : Help needed\nMain -> Final\n```'}]}],
  currentChatId:'c1',mcp:[],stats:{},draft:''};}
