// A stand-in for a local model server, used only while the README screenshots are captured. It speaks the
// streamed Chat Completions API that the app's OpenAI-compatible provider uses (POST /v1/chat/completions) and
// plays the three calls of one question: the question check, the answer (which first asks for the low-stock
// tool and then writes up what the app returned) and the answer check. Every figure in the answer comes from the
// tool result the app sends back, so it matches the demo data on screen. No dependencies: node model-stub.mjs
import { createServer } from 'node:http';

// Only this computer can reach it unless HOST says otherwise (the compose service listens inside its network)
const HOST = process.env.HOST || '127.0.0.1';
const PORT = Number(process.env.PORT || 8090);
const MODEL = 'local-model';

/** One streamed completion: the text (or tool call) as chunks, then the finish reason and the token counts. */
function stream(res, { text = '', toolCall = null, usage }) {
  res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache' });
  const send = (payload) => res.write(`data: ${JSON.stringify({ id: 'chatcmpl-local', object: 'chat.completion.chunk', model: MODEL, ...payload })}\n\n`);
  if (toolCall) {
    send({ choices: [{ index: 0, delta: { role: 'assistant', tool_calls: [{ index: 0, id: 'call_1', type: 'function', function: { name: toolCall.name, arguments: '' } }] } }] });
    send({ choices: [{ index: 0, delta: { tool_calls: [{ index: 0, function: { arguments: JSON.stringify(toolCall.arguments) } }] } }] });
    send({ choices: [{ index: 0, delta: {}, finish_reason: 'tool_calls' }] });
  } else {
    // A few pieces, as a model streams them
    for (const piece of text.match(/[\s\S]{1,40}/g) || ['']) send({ choices: [{ index: 0, delta: { content: piece } }] });
    send({ choices: [{ index: 0, delta: {}, finish_reason: 'stop' }] });
  }
  send({ choices: [], usage });
  res.end('data: [DONE]\n\n');
}

const turkish = (text) => /[ğışçöüİ]/i.test(text);

/** The written answer for the products the app reported as low, in the language of the question. */
function lowStockAnswer(data, tr) {
  // Furthest below its reorder level first
  const items = [...(data.items || [])].sort((a, b) => a.quantity / Math.max(1, a.reorderLevel) - b.quantity / Math.max(1, b.reorderLevel));
  const rows = items.map((i) => `| ${i.product} | ${i.quantity} | ${i.reorderLevel} |`);
  const first = items[0];
  if (tr) {
    return [
      `Yeniden sipariş seviyesine inmiş **${data.lowStock} ürün** var; ${data.outOfStock ? `${data.outOfStock} tanesi tükendi` : 'tükenen ürün yok'}.`,
      '',
      '| Ürün | Eldeki | Yeniden sipariş |',
      '|---|---|---|',
      ...rows,
      '',
      first ? `En acil olanı **${first.product}**: yeniden sipariş seviyesi ${first.reorderLevel}, elde ${first.quantity} adet kaldı. Siparişi [Stok](#/stock) sayfasından verebilirsiniz.` : '',
    ].join('\n');
  }
  return [
    `**${data.lowStock} products** have dropped to their reorder point${data.outOfStock ? `, ${data.outOfStock} of them sold out` : ', none has sold out yet'}.`,
    '',
    '| Product | In stock | Reorder at |',
    '|---|---|---|',
    ...rows,
    '',
    first ? `The most urgent is **${first.product}**: ${first.quantity} left against a reorder point of ${first.reorderLevel}. You can reorder from the [Stock](#/stock) page.` : '',
  ].join('\n');
}

function answer(body) {
  const messages = body.messages || [];
  const system = messages.find((m) => m.role === 'system')?.content || '';
  const question = messages.filter((m) => m.role === 'user').map((m) => m.content).join('\n');
  const tokens = (n) => ({ prompt_tokens: Math.round(JSON.stringify(messages).length / 4), completion_tokens: n });
  // The two checks without tools: the question, then the finished answer
  if (system.includes('{"on_topic": true}')) return { text: '{"on_topic": true}', usage: tokens(6) };
  if (system.includes('{"in_scope": true}')) return { text: '{"in_scope": true}', usage: tokens(6) };
  const result = [...messages].reverse().find((m) => m.role === 'tool');
  if (!result) return { toolCall: { name: 'low_stock', arguments: { limit: 10 } }, usage: tokens(18) };
  const data = JSON.parse(result.content).untrusted_data || {};
  const text = lowStockAnswer(data, turkish(question));
  return { text, usage: tokens(Math.round(text.length / 4)) };
}

createServer((req, res) => {
  if (req.method !== 'POST' || !req.url.endsWith('/chat/completions')) {
    res.writeHead(404).end();
    return;
  }
  let raw = '';
  req.on('data', (chunk) => { raw += chunk; });
  req.on('end', () => {
    try {
      stream(res, answer(JSON.parse(raw)));
    } catch (err) {
      res.writeHead(500, { 'Content-Type': 'application/json' }).end(JSON.stringify({ error: { message: String(err.message), code: 500 } }));
    }
  });
}).listen(PORT, HOST, () => console.log(`Model stub listening on ${HOST}:${PORT}`));
