/* Product artwork: when a product has no uploaded photo, draw a clean line illustration
   chosen from its name and category, on a tinted "shelf card". Used across the back office. */
(function () {
  'use strict';

  const ICONS = {
    phone: '<rect x="38" y="18" width="44" height="84" rx="9"/><path d="M54 26h12"/><circle cx="60" cy="92" r="3"/><rect x="44" y="34" width="32" height="48" rx="2" opacity=".35"/>',
    laptop: '<rect x="26" y="30" width="68" height="44" rx="4"/><rect x="33" y="37" width="54" height="30" rx="1" opacity=".35"/><path d="M16 80h88l-6 10H22z"/>',
    headphones: '<path d="M30 74V60a30 30 0 0 1 60 0v14"/><rect x="24" y="70" width="16" height="26" rx="6"/><rect x="80" y="70" width="16" height="26" rx="6"/>',
    earbuds: '<rect x="34" y="52" width="52" height="36" rx="18"/><path d="M60 52v36" opacity=".35"/><path d="M44 46c0-10 6-16 12-16M76 46c0-10-6-16-12-16"/><circle cx="56" cy="30" r="5"/><circle cx="64" cy="30" r="5"/>',
    speaker: '<rect x="24" y="40" width="72" height="44" rx="20"/><circle cx="46" cy="62" r="10"/><circle cx="74" cy="62" r="10"/><path d="M40 40v-6M80 40v-6"/>',
    espresso: '<rect x="30" y="22" width="60" height="18" rx="4"/><path d="M36 40v40M84 40v40M30 96h60"/><path d="M50 40v10h20V40"/><path d="M48 66h24v14a6 6 0 0 1-6 6H54a6 6 0 0 1-6-6z"/><path d="M72 70h4a4 4 0 0 1 0 8h-4"/>',
    grinder: '<path d="M44 18h32l-6 22H50z"/><rect x="40" y="40" width="40" height="44" rx="6"/><circle cx="60" cy="58" r="7"/><path d="M36 96h48M44 84v12M76 84v12"/>',
    backpack: '<path d="M38 40a22 22 0 0 1 44 0v52a6 6 0 0 1-6 6H44a6 6 0 0 1-6-6z"/><path d="M50 40v-8a10 10 0 0 1 20 0v8"/><rect x="46" y="62" width="28" height="22" rx="4"/><path d="M46 70h28"/>',
    mat: '<rect x="22" y="56" width="62" height="30" rx="4"/><circle cx="88" cy="58" r="14"/><circle cx="88" cy="58" r="7" opacity=".35"/><path d="M30 64h46M30 72h46M30 80h46" opacity=".35"/>',
    kettle: '<path d="M34 54h46v34a10 10 0 0 1-10 10H44a10 10 0 0 1-10-10z"/><path d="M42 54c0-10 8-16 15-16s15 6 15 16"/><path d="M80 62c8-2 14 2 16-12"/><path d="M34 62c-8 0-10 14 0 16"/><path d="M52 38v-6h10v6"/>',
    poles: '<path d="M38 20l14 82M82 20L68 102"/><path d="M34 22h10M76 22h10"/><path d="M40 34l6 1M74 35l6-1" stroke-width="6"/><circle cx="51" cy="94" r="4"/><circle cx="69" cy="94" r="4"/>',
    sleeve: '<rect x="20" y="34" width="80" height="56" rx="8"/><path d="M20 46h80"/><path d="M84 40h8" stroke-width="4"/><path d="M32 60h30M32 70h22" opacity=".35"/>',
    monitor: '<rect x="22" y="22" width="32" height="76" rx="5"/><rect x="66" y="22" width="32" height="76" rx="5"/><circle cx="38" cy="40" r="6"/><circle cx="38" cy="72" r="12"/><circle cx="82" cy="40" r="6"/><circle cx="82" cy="72" r="12"/>',
    box: '<path d="M60 22l34 16v44L60 98 26 82V38z"/><path d="M26 38l34 16 34-16M60 54v44"/><path d="M43 30l34 16" opacity=".35"/>',
  };

  const RULES = [
    [/sleeve|case/i, 'sleeve'], [/monitor/i, 'monitor'], [/kettle/i, 'kettle'], [/pole/i, 'poles'],
    [/earbud|buds/i, 'earbuds'], [/headphone/i, 'headphones'], [/speaker/i, 'speaker'],
    [/laptop|book/i, 'laptop'], [/phone/i, 'phone'], [/espresso|coffee machine|barista/i, 'espresso'],
    [/grinder/i, 'grinder'], [/backpack|bag/i, 'backpack'], [/mat|yoga/i, 'mat'],
  ];

  // Calm, paper-like tints; the accent is the icon stroke
  const PALETTES = [
    ['#E6ECF5', '#1B2A4A'], ['#F4EBD9', '#5B4511'], ['#E3F0EA', '#1F5F4E'], ['#F1E6EC', '#5E2D47'],
    ['#E9E7F4', '#36306A'], ['#F2ECE4', '#5A3A22'], ['#E5EFF1', '#1E4E58'],
  ];

  function hash(text) {
    let h = 0;
    for (let i = 0; i < text.length; i++) h = (h * 31 + text.charCodeAt(i)) | 0;
    return Math.abs(h);
  }

  function kindOf(name, category) {
    const text = `${name || ''} ${category || ''}`;
    const rule = RULES.find(([re]) => re.test(text));
    return rule ? rule[1] : 'box';
  }

  /**
   * Returns an inline SVG string for a product. With { label: false } (a thumbnail next to the product's name) the
   * drawing is decoration and hidden from screen readers; otherwise it is an image named after the product.
   */
  function art(product, opts = {}) {
    const name = product.name || '';
    const category = product.categoryName || '';
    const [bg, ink] = PALETTES[hash(category || name) % PALETTES.length];
    const kind = kindOf(name, category);
    const named = opts.label !== false;
    const role = named ? `role="img" aria-label="${name.replace(/[<&]/g, '').replace(/"/g, '&quot;')}"` : 'aria-hidden="true"';
    const label = named ? `<title>${name.replace(/[<&]/g, '')}</title>` : '';
    return `<svg class="art" viewBox="0 0 120 120" ${role} preserveAspectRatio="xMidYMid slice">${label}
      <rect width="120" height="120" fill="${bg}" stroke="none"/>
      <path d="M0 100h120v20H0z" fill="${ink}" opacity=".05" stroke="none"/>
      <g transform="translate(18 14) scale(.7)" fill="none" stroke="${ink}" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round">${ICONS[kind]}</g>
    </svg>`;
  }

  /** <img> for uploaded photos, artwork otherwise; a thumbnail beside the name has an empty text alternative. */
  function productImage(product, opts = {}) {
    if (product.imageUrl) {
      const alt = opts.label === false ? '' : (product.name || '').replace(/[<&]/g, '').replace(/"/g, '&quot;');
      return `<img class="art" src="${product.imageUrl}" alt="${alt}" loading="lazy">`;
    }
    return art(product, opts);
  }

  window.DepotlyArt = { art, productImage };
})();
