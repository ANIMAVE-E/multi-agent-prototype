import { readFileSync } from 'node:fs';
const html = readFileSync('index.html', 'utf8');
let fails = 0;
const check = (name, ok) => { console.log((ok ? 'PASS' : 'FAIL') + ': ' + name); if (!ok) fails++; };

check('pool state + persistence', html.includes('var providerPool=[]') && html.includes('providerPool:providerPool'));
check('pool settings UI', html.includes('Provider key pool') && html.includes('poolAdd') && html.includes('wirePoolSheet'));
check('create from pool', html.includes('pool_provider') && html.includes('poolSourceFor(args)'));
check('pool tools in site_access', ['pool_list', 'pool_models', 'pool_test_models'].every(t => html.includes(t)));
check('manifest pool masked', html.includes('providerPool:(typeof providerPool') && html.includes('masked (set, fingerprint'));
check('leader prompt pool info', html.includes('poolInfoForLeader()'));
check('no raw key in poolMasked', !/poolMasked[\s\S]{0,400}apiKey:e\.apiKey/.test(html));

// functional: datasheet parsing (OpenRouter pricing/context/free)
const start = html.indexOf('function parseModelDatasheets');
const end = html.indexOf('function poolLoadModels');
const src = html.slice(start, end);
const parseModelDatasheets = new Function('modelCaps', src + ';return parseModelDatasheets;')(() => []);
const sheets = parseModelDatasheets({ data: [
  { id: 'meta-llama/llama-3.3-70b-instruct:free', name: 'Llama free', context_length: 131072,
    pricing: { prompt: '0', completion: '0' }, architecture: { modality: 'text->text' },
    supported_parameters: ['tools'] },
  { id: 'openai/gpt-4o-mini', context_length: 128000,
    pricing: { prompt: '0.00000015', completion: '0.0000006' } },
  { id: 'models/gemini-2.5-flash', inputTokenLimit: 1048576,
    supportedGenerationMethods: ['generateContent'] },
  { id: 'models/text-embedding-004', supportedGenerationMethods: ['embedContent'] },
]});
check('free model first + flagged', sheets[0].free === true && sheets[0].id.endsWith(':free'));
check('pricing per 1M', sheets.find(m => m.id === 'openai/gpt-4o-mini').priceIn === 0.15);
check('context parsed', sheets[0].context === 131072);
check('capabilities parsed', sheets[0].capabilities.includes('tools'));
check('gemini prefix stripped, embed filtered',
  sheets.some(m => m.id === 'gemini-2.5-flash') && !sheets.some(m => m.id.includes('embedding')));

console.log(fails ? fails + ' FAIL' : 'ALL PASS');
process.exit(fails ? 1 : 0);
