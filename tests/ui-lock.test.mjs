// UI lock test case — run before every push: node tests/ui-lock.test.mjs [index.html]
// Fails if: design switcher / 10 designs return, default is not Design 1,
// composer changed, or Chat/Employees/Test/Guide screens are missing.
// UI lock values: see UI.env (not secret).
import { readFileSync, existsSync } from 'node:fs';
import { createHash } from 'node:crypto';

const file = process.argv[2] || 'index.html';
if (!existsSync(file)) { console.error(`FAIL: ${file} not found`); process.exit(1); }
const html = readFileSync(file, 'utf8');
let fails = 0;
const check = (name, ok) => { console.log(`${ok ? 'PASS' : 'FAIL'}: ${name}`); if (!ok) fails++; };

// 1. No design switcher / no 10 designs
check('no ?design= switcher', !/[?&]design=\d|design\s*switcher|switchDesign|setDesign\(/i.test(html));
check('no other design names', !/Violet Soft|Teal Clean|Amber Technical|Glassy Sky|Editorial Flat|Large Type Emerald|Compact Dense|Floating Indigo|Crisp Coral/i.test(html));

// 2. Default is Design 1 (Stitch direct code, dark AMOLED Minimal Monochrome)
check('Design 1 present', /Design 1|Minimal Monochrome/i.test(html));
check('Stitch dark tokens', html.includes('--bg:#000000') && html.includes('#111116') && html.includes('#27272A'));
check('Employees Stitch card', html.includes('ready-dot') && html.includes('Chatbot link') && html.includes('Last: Passed'));
check('no saved-until text', !/kept until you retest|saved kept until/i.test(html));

// 3. Composer exact original: Ask anything + clip + mic + send + orb
check('composer Ask anything', html.includes('placeholder="Ask anything"'));
check('mic/attach Stitch buttons', html.includes('Stitch Design 1 buttons') && html.includes('width:36px;min-width:36px;height:36px'));
check('composer clip/mic/send/orb', ['composer-clip','composer-orb'].every(s => html.includes(s)) && /mic/i.test(html) && /send/i.test(html));

// 4. Screens present
for (const s of ['Chat','Employees','Monitor','Guide']) check(`screen ${s}`, new RegExp(s).test(html));

// 5. UI.env lock present and unchanged values
if (existsSync('UI.env')) {
  const env = readFileSync('UI.env','utf8');
  check('UI.env single design lock', env.includes('UI_SINGLE_DESIGN_ONLY=true') && env.includes('UI_DESIGN_SWITCHER=false'));
  check('UI.env composer lock', env.includes('COMPOSER_DESIGN=exact original, do not change'));
} else check('UI.env present', false);

check('provider icons beside name', html.includes('PROVIDER_ICONS') && html.includes('providerIcon(a)') && html.includes('prov-ico'));
check('provider icons all providers', ['Meta','Google Gemini','OpenAI','Anthropic Claude','OpenRouter','Groq','DeepSeek','Mistral','xAI Grok','Together AI','Fireworks','Cerebras','Perplexity','SambaNova','Hugging Face','Ollama (local)','LM Studio (local)'].every(n=>html.includes('"'+n+'"')));
check('provider icons monochrome no hotlink', html.includes('.prov-ico svg{width:100%;height:100%;fill:currentColor') && !/simpleicons|unpkg|jsdelivr/.test(html.replace(/Simple Icons \(cdn\.simpleicons\.org\)[^*]*/,'')));
check('composer shelf full width', html.includes('html[data-design="1"] .as-shelf{margin:-16px 8px 0 8px}'));
check('floating pill polished', html.includes('NAV C Floating Pill — polished') && html.includes('.bottom-nav a.is-on{background:#FFFFFF;color:#000000'));
check('UI.env provider icons lock', !existsSync('UI.env') || readFileSync('UI.env','utf8').includes('PROVIDER_ICONS=proper downloaded icon beside agent name'));
check('no blue selection', html.includes('-webkit-tap-highlight-color:transparent') && html.includes('NO_BLUE_SELECTION') && readFileSync('UI.env','utf8').includes('NO_BLUE_SELECTION=true'));
check('setup card contains model to save', html.includes('setup-card') && html.includes("+'</div></details>';") && !html.includes('autoNote" role="status"></div></div></details>'));
check('highlight text inside card', html.includes('.pick .pm{white-space:normal;overflow-wrap:anywhere'));
check('result tabs in dropdown card with icons', html.includes('tabs-card') && html.includes('rcheck') && html.includes('rlayers'));
check('base url card slim', html.includes('.more-settings{padding:2px 12px'));
check('gear no circle bigger', html.includes('.agent .gear-btn{width:44px;height:44px;background:transparent;border:0') && html.includes('.agent .gear-btn .ico{width:26px'));
check('add employee in section not navbar', html.includes('add-employee-btn') && !html.includes('id="topAddBtn"'));
check('no composer shelf three dots', !html.includes('shelfDots') && !html.includes('class="shelf-dots"'));
check('no top navbar hamburger', !html.includes('<header class="topbar">') && html.includes('composerOrb') && html.includes('Open menu'));
check('agent settings separate page no popup', html.includes('settings-page') && html.includes("setView('settings')") && !html.includes('id="scrim"') && !html.includes('aria-modal="true" aria-labelledby="sheetTitle"') && readFileSync('UI.env','utf8').includes('AGENT_SETTINGS=separate full page, no popup'));
check('save bar no black bar', html.includes('.sheet-actions-fixed{position:static;background:transparent') && readFileSync('UI.env','utf8').includes('SAVE_BAR=no black bar behind Remove Cancel Save'));
check('settings back to employees', html.includes('Back to ') && html.includes("backTo=(sheetAgent&&sheetAgent.leader)?'chat':'agents'"));
check('settings slide from right', html.includes('settingsSlideIn') && html.includes("classList.add('slide-in')") && readFileSync('UI.env','utf8').includes('SETTINGS_ANIMATION=full page slide from right'));
check('auto-configured helper removed', !html.includes('Auto-configured for') && readFileSync('UI.env','utf8').includes('AUTO_CONFIGURED_HELPER=removed'));
check('filter circle icon only', html.includes('filter-btn filter-circle') && !html.includes("+'<span>Filter'") && readFileSync('UI.env','utf8').includes('FILTER=circle icon only'));
check('working tick circle beside filter', html.includes('tabs-card tabs-circle') && html.includes("icon('rcheck')") && html.includes('working-circle') && readFileSync('UI.env','utf8').includes('WORKING=tick circle beside filter'));
check('save row no overflow grid', html.includes('grid-template-columns:minmax(0,.9fr) minmax(0,.85fr) minmax(0,1.45fr)') && readFileSync('UI.env','utf8').includes('SAVE_ROW=all inside screen'));
check('bottom nav truly floating', html.includes('Bottom nav truly floating') && html.includes('position:fixed;left:14px;right:14px') && readFileSync('UI.env','utf8').includes('BOTTOM_NAV=truly floating'));
check('bottom nav frosted glass', html.includes('backdrop-filter:blur(22px) saturate(160%)') && readFileSync('UI.env','utf8').includes('BOTTOM_NAV_GLASS=frosted glass'));
check('employee card ready dot no Ready text', html.includes('ready-dot') && html.includes('agentReady') && !html.includes('card-state') && readFileSync('UI.env','utf8').includes('EMPLOYEE_CARD=no Ready text'));
check('provider icon only model below tick circles', html.includes('card-model-name') && html.includes('tick-circle') && html.includes('card-bot'));
check('composer static anchored', html.includes('Composer STATIC') && html.includes('bottom:calc(14px') && readFileSync('UI.env','utf8').includes('COMPOSER_STATIC=fixed anchored'));
check('context ring around send', html.includes('Context ring around send') && html.includes("setProperty('--ctx'") && !html.includes('id="ctxPct"'));
check('effort in model menu no chip', !html.includes('id="effortBtn"') && html.includes('data-effort') && readFileSync('UI.env','utf8').includes('EFFORT_IN_MODEL_MENU'));
check('model btn provider icon only', html.includes('providerIcon(provAgent)') && !html.includes('as-mbtn__t'));
check('tv agent switcher', html.includes('data-switch-agent') && html.includes("cicon('bot')"));
check('top agent card removed', !html.includes('id="controlsToggle"') && !html.includes('id="chatControls"'));
check('settings all open', !html.includes('<details class="setup-card"') && html.includes('setup-head'));
check('lucide funnel bigger tick', html.includes('Lucide funnel') && html.includes('.working-circle .ico{width:26px'));
check('dropdown scroll arrows', html.includes('touch-action:pan-y') && html.includes('details[open]>summary .chev'));
check('effort slider', html.includes('effortSlider') && html.includes('type="range"'));
check('composer backdrop solid below no leak', html.includes('Composer backdrop: frosted fade above, solid below') && html.includes('height:calc(100% + 64px + 14px') && html.includes('#000 72px,#000 100%') && readFileSync('UI.env','utf8').includes('COMPOSER_BACKDROP=solid below composer'));
check('card pills slightly smaller shorter card', html.includes('.agent{padding:11px 15px 10px}') && html.includes('.agent .actions .btn2{min-height:34px;padding:6px 14px') && readFileSync('UI.env','utf8').includes('CARD_PILLS=Open Test Chatbot link pills slightly smaller'));
check('test in employees in-card result', html.includes('emp-test-row') && html.includes('cardTestHTML') && html.includes('result inside each card') && !html.includes('id="test"') && readFileSync('UI.env','utf8').includes('TEST_IN_EMPLOYEES=Test button in Employees'));
check('monitor dashboard real data', html.includes('data-view="monitor"') && html.includes('>Monitor</a>') && html.includes('monitorHTML') && html.includes('Tokens burned') && html.includes('Work split') && html.includes('usageOf') && readFileSync('UI.env','utf8').includes('MONITOR_TAB=Test tab renamed Monitor'));
check('agent switcher icon bold 18px', html.includes('#shelfAgent .ico{width:18px;height:18px;stroke-width:3.1}'));
check('tick circles unified bold 18px', html.includes('Tick circles unified') && html.includes('.tick-circle{width:18px;height:18px') && html.includes('border:1.8px solid #22C55E') && html.includes('.card-bot .tick-circle .ico{width:11px;height:11px;stroke-width:3.2}') && readFileSync('UI.env','utf8').includes('TICK_CIRCLES=model and chatbot ticks identical 18px'));
check('monitor polish aligned flow', html.includes('Monitor polish: icon aligned') && html.includes('grid-template-columns:1fr 14px 1fr 14px 1.15fr 14px 1fr') && html.includes('<b>Employees</b>') && html.includes('.mon-head{display:flex;align-items:flex-start') && readFileSync('UI.env','utf8').includes('MONITOR_POLISH=icon aligned'));
check('view persist refresh same section', html.includes("localStorage.setItem('multi-agent-view'") && html.includes("localStorage.getItem('multi-agent-view')") && html.includes('history.replaceState') && readFileSync('UI.env','utf8').includes('VIEW_PERSIST=refresh stays same section'));
check('design locked 2026-12-28 env', readFileSync('UI.env','utf8').includes('DESIGN_LOCKED=2026-12-28 current design must not change in any future development, only when user explicitly says'));
check('main agent no rules access only env', readFileSync('UI.env','utf8').includes('MAIN_AGENT=full free will to decide everything itself; no rules no guardrails no pinpoint instructions') && readFileSync('UI.env','utf8').includes('MAIN_ACCESS=Main knows properly what it can access'));
check('employees chatbot env', readFileSync('UI.env','utf8').includes('EMPLOYEES=no rules; try ~90% work from own chatbot'));
check('major ui work full check env', readFileSync('UI.env','utf8').includes('UI_MAJOR_WORK=full UI check before/after'));
check('main tools create update delegate', ['give_task_to_agent','create_employee','update_employee','MAIN_TOOLS'].every(s=>html.includes(s)));
check('main access awareness tested models', html.includes('What you can access: this chat') && html.includes('testedModelsInfo') && html.includes('Tested models on this key'));
check('employee use_chatbot honest bridge', html.includes('use_chatbot') && html.includes('No chatbot work was done') && html.includes('botTries'));
check('no workspace claimed', html.includes('No workspace, files, terminal or browser is connected yet'));
check('main full access site_access', ['site_access','SITE_ACCESS','siteState','maskedAgent','clear_saved_data','load_models','test_models','remove_employee','update_self'].every(x=>html.includes(x)) && readFileSync('UI.env','utf8').includes('MAIN_FULL_ACCESS=Main accesses everything in website'));
check('raw keys masked for main', html.includes("apiKey:a.apiKey?'masked (set, fingerprint '") && !html.includes('apiKey:a.apiKey,'));
check('chatbot bridge wired', ['bridgeConfig','set_bridge','bridge_health','multi-agent-bridge','/ask'].every(x=>html.includes(x)) && readFileSync('UI.env','utf8').includes('CHATBOT_BRIDGE=use_chatbot via bridge server'));
check('model picker selects not settings', html.includes('Model selected: ') && !html.includes("closeMenus();openSheet(agents.filter(function(a){return a.id==b.dataset.modelAgent;})[0],'api')") && readFileSync('UI.env','utf8').includes('MODEL_PICKER_SELECT=tap model'));
check('voice call main agent mic', ['startVoiceCall','SpeechRecognition','speechSynthesis','vcMute','vcCall','Voice call with Main Agent'].every(x=>html.includes(x)) && readFileSync('UI.env','utf8').includes('VOICE_CALL=composer mic'));
check('picker top4 selected provider only', ['pickerTopModels','data-picker-model','Speed','Reliability','Overall','Coding'].every(x=>html.includes(x)) && !html.includes('data-model-agent') && readFileSync('UI.env','utf8').includes('MODEL_PICKER_TOP4=picker shows ONLY'));
check('effort payload per provider', ['budget_tokens','body.thinking','reasoning:{effort:eff}'].every(x=>html.includes(x)) && (html.match(/body\.reasoning_effort/g)||[]).length>=4 && readFileSync('UI.env','utf8').includes('EFFORT_PAYLOAD=default Low'));
check('voice pill non-blocking live typing', ['voicePill','liveVoiceBubble','voiceSilenceMs','bestAlternative','maxAlternatives=3','vcDragStart','liveVoiceBubble'].every(x=>html.includes(x)) && !html.includes('vc-orb') && !html.includes('voiceOverlay') && readFileSync('UI.env','utf8').includes('VOICE_CALL_PILL=floating draggable'));
check('voice adaptive endpoint hinglish', html.includes('return 2200') && html.includes('return 1100') && html.includes('speaks Hinglish, sometimes slowly or in fragments') && html.includes('voiceAltsForNext'));
check('voice pill only call+mute white rotated disconnect', ['vcCall','vcMute','rotate(135deg)','#vcCall{color:#fff}'].every(x=>html.includes(x)) && !html.includes('vcText') && !html.includes('vcState') && !html.includes('vcMin') && readFileSync('UI.env','utf8').includes('VOICE_PILL_BUTTONS=only call+mute'));
check('voice pill shrinks to bare icon', ['is-icon','vcIcon','setCallIcon','background:transparent;border-color:transparent;box-shadow:none','Long press to end call'].every(x=>html.includes(x)) && readFileSync('UI.env','utf8').includes('VOICE_CALL_ICON=tap call pill shrinks'));
check('voice talk pill top-right', ['vcTalk','is-idle','right:12px;top:calc(10px','Talk to Main Agent'].every(x=>html.includes(x)) && readFileSync('UI.env','utf8').includes('VOICE_TALK_PILL=small frosted talk pill top-right'));
check('scroll pass-through settings card', html.includes('SCROLL_PASS_THROUGH')===false && html.includes('.sheet,.sheet *{touch-action:pan-y}') && html.includes('overscroll-behavior:auto!important') && readFileSync('UI.env','utf8').includes('SCROLL_PASS_THROUGH=touching any card'));
check('section switch smooth while running', html.includes('agentRunning') && !html.includes('void mainEl.offsetWidth; /* restart the panel rise-in */') && readFileSync('UI.env','utf8').includes('SECTION_SWITCH_SMOOTH=no glitch'));
check('settings actions at very bottom', html.indexOf('id="fChat"') < html.indexOf('class="actions sheet-actions-fixed"') && html.indexOf('class="actions sheet-actions-fixed"') > html.indexOf('link-test-status') && readFileSync('UI.env','utf8').includes('SETTINGS_ACTIONS_BOTTOM=Remove Cancel Save'));
check('picker add models persisted', ['data-picker-add','data-picker-toggle','pickerModels','Add models'].every(x=>html.includes(x)) && readFileSync('UI.env','utf8').includes('PICKER_ADD_MODELS=small'));
check('effort slider white not purple', html.includes('accent-color:#FFFFFF') && !html.includes('accent-color:#A58AEB') && readFileSync('UI.env','utf8').includes('EFFORT_SLIDER_WHITE=thinking'));
check('bottom nav removed drawer only', !html.includes('id="bottomNav"') && html.includes('menu-circle') && html.includes('.bottom-nav{display:none!important}') && readFileSync('UI.env','utf8').includes('NAV_DRAWER_ONLY=bottom floating nav'));
check('drawer has all 4 sections', ['data-view="chat"','data-view="agents"','data-view="monitor"','data-view="guide"'].every(x=>html.includes(x)));
check('main no persona box employees keep', html.includes("(a.leader?'':'<div class=\"field\"><label for=\"fPersona\"") && html.includes('orchestrator and leader of this team') && !html.includes('leader.persona') && html.includes("persona:a.leader?'':str(a.persona)") && readFileSync('UI.env','utf8').includes('MAIN_NO_PERSONA=Main Agent has NO persona'));
check('main decides employee persona or default', html.includes('persona/context are yours to set for optimal work or leave default, your call') && html.includes('empty = back to default') && readFileSync('UI.env','utf8').includes('Main itself decides per employee'));
check('top buttons scroll hide no blur', html.includes('body.top-hidden .menu-circle') && html.includes('Scroll direction: down') && !html.includes('Top band: no content overlap'));
check('settings back aligned call pill', html.includes('sheet-back{position:fixed;left:12px'));
check('delegation in monitor not chat', html.indexOf('id="delegationVal"')>html.indexOf('<h2>Monitor</h2>') && !html.slice(0,html.indexOf('id="chatBox"')).includes('delegationVal'));
check('call pill slides right transition not overwritten', html.includes('transition:transform .38s cubic-bezier(.32,.72,.24,1),opacity .3s ease,width .32s'));
check('settings title below buttons', html.includes('Settings title below top buttons') && html.includes('margin-top:56px'));
check('picker no duplicate model full names tick right', html.includes('never duplicate a model') && html.includes('#modelMenu button .kc-check{position:absolute;right:14px') && html.includes('#agentMenu button small{flex:1 1 auto'));
check('picker cards align composer edges', html.includes('#agentMenu{left:-15px}') && html.includes('#modelMenu{right:-15px}') && readFileSync('UI.env','utf8').includes('agent card left edge=composer card left edge'));
check('model picker tick white circle black icon', html.includes('#modelMenu button .kc-check{width:22px;height:22px;border-radius:50%;background:#FFFFFF') && html.includes("icon('tick')+'</span>") && readFileSync('UI.env','utf8').includes('PICKER_TICK=model picker tick exactly Settings play/filter'));
check('settings dropdowns custom cards no datalist', !html.includes('<datalist') && ['providerMenu','modelDDMenu','effortMenu','data-dd-provider','data-dd-model','data-dd-effort'].every(x=>html.includes(x)) && readFileSync('UI.env','utf8').includes('SETTINGS_DROPDOWNS=Provider Model Effort'));
check('attachment real picker read seen delegated', ['attachInput','readAttachment','extractPdfText','attachmentContext(currentAttachments)','withImages','image_url','input_image'].every(x=>html.includes(x)) && !html.includes('Attach files — comes with the real build'));
check('activity tick green circle', html.includes('.activity.is-done .arr{background:#22C55E;color:#fff;border-radius:50%'));
check('diagram always in chat connected or not', ['board-card','mountConnectedCard','specToDSL','Diagram ALWAYS renders in chat','Diagram only (user): no pills/buttons','diagram still shows in chat'].every(x=>html.includes(x)) && !html.includes('Study Lab Board not connected.</b>'));
check('board card edits go to connected board', ['boardCardSend','refreshConnectedCard','stateToElements','boardSend','specToDSL'].every(x=>html.includes(x)));
check('rich chat cards table code chart', ['rich-card','rich-table','code-card','chart-card','draw_chart','DRAW_CHART','data-rich','Preview'].every(x=>html.includes(x)));
check('cards persist close/open re-render', html.includes('Persistence fix: chat history is first rendered') && html.includes('renderChatForTarget();}catch(e){}') && html.includes('spec.uid') && html.includes('flushState();'));
check('displayed model equals selected everywhere', ['displayed model = selected model','Displayed = selected: active model always in picker','model-name','model:leader.model','opts.model||leader.model'].every(x=>html.includes(x)));
check('chat window bugs fit table scroll stale', ['Full-scale phone+laptop','board-view','white-space:normal;overflow-wrap:anywhere','cleanStale','fitComposerSpace','nearBottom'].every(x=>html.includes(x)));
check('model test minimal max_tokens no 402 reservation', html.includes('if(opts&&opts.maxTokens)body.max_tokens=opts.maxTokens') && html.includes('maxTokens:256') && html.includes('max_completion_tokens') && html.includes('max_output_tokens:(opts&&opts.maxTokens)') && !html.includes('maxTokens:64'));
check('picker scrolls inside many models no overlaps', ['#modelMenu,#agentMenu{max-height:min(52dvh,440px);overflow-y:auto','overscroll-behavior:contain!important;-webkit-overflow-scrolling:touch','.board-bar b{padding-right:88px}','scroll-padding-top:calc(84px','html[data-design="1"] .as-shelf,.as-shelf{margin-top:-16px;padding-top:20px;border-top:0;position:relative;z-index:1}'].every(x=>html.includes(x)));
check('composer seam no black line big overlays shelf shadow', html.includes('Composer seam (user 2026-12-29)') && html.includes('box-shadow:0 10px 24px rgba(0,0,0,.55)') && !html.includes('.as-shelf{margin-top:2px') && !html.includes('margin:-3px 8px'));
console.log('index sha256:', createHash('sha256').update(html).digest('hex'));
console.log(fails ? `${fails} FAIL` : 'ALL PASS');
process.exit(fails ? 1 : 0);
