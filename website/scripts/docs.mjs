import { copyFileSync, mkdirSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { Marked } from 'marked';

export const SITE_URL = 'https://vedanthvdev.github.io/affected-tests/';
export const REPO_URL = 'https://github.com/vedanthvdev/affected-tests';
export const PORTAL_URL = 'https://plugins.gradle.org/plugin/io.github.vedanthvdev.affectedtests';
export const MAVEN_URL = 'https://central.sonatype.com/artifact/io.github.vedanthvdev/affected-tests-gradle';
export const SITE_NAME = 'Affected Tests';

const here = dirname(fileURLToPath(import.meta.url));
export const CONTENT_DIR = join(here, '..', 'content');
export const OUT_DIR = join(here, '..', 'public');
export const DIAGRAM_SVG = join(here, '..', '..', 'docs', 'architecture.svg');
export const DECISION_TREE_SVG = join(here, '..', '..', 'docs', 'decision-tree.svg');

const escapeHtml = (value) =>
  String(value).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

export const slugify = (text) =>
  text
    .toLowerCase()
    .replace(/<[^>]+>/g, '')
    .replace(/&[a-z]+;/g, '')
    .replace(/[^a-z0-9\s-]/g, '')
    .trim()
    .replace(/\s+/g, '-');

export function parseFrontMatter(source, file = 'page') {
  const match = /^---\n([\s\S]*?)\n---\n?/.exec(source);
  if (!match) throw new Error(`${file}: missing front matter`);
  const meta = {};
  for (const line of match[1].split('\n')) {
    const at = line.indexOf(':');
    if (at < 0) continue;
    meta[line.slice(0, at).trim()] = line.slice(at + 1).trim();
  }
  for (const key of ['title', 'description', 'order']) {
    if (!meta[key]) throw new Error(`${file}: front matter needs "${key}"`);
  }
  return { meta: { ...meta, order: Number(meta.order) }, body: source.slice(match[0].length) };
}

export function renderMarkdown(body, { slug }) {
  const headings = [];
  const used = new Map();
  const marked = new Marked({ gfm: true });
  marked.use({
    renderer: {
      heading({ tokens, depth }) {
        const inline = this.parser.parseInline(tokens);
        const base = slugify(inline) || 'section';
        const seen = used.get(base) ?? 0;
        used.set(base, seen + 1);
        const id = seen ? `${base}-${seen}` : base;
        if (depth === 2) headings.push({ id, text: inline.replace(/<[^>]+>/g, '') });
        return `<h${depth} id="${id}"><a class="anchor" href="#${id}" aria-hidden="true">#</a>${inline}</h${depth}>\n`;
      },
      link({ href, title, tokens }) {
        const text = this.parser.parseInline(tokens);
        const internal = /^([a-z0-9-]+)\.md(#[\w-]+)?$/.exec(href);
        let target = href;
        if (internal) {
          const base = slug === 'index' ? './' : '../';
          const path = internal[1] === 'index' ? base : `${base}${internal[1]}/`;
          target = `${path}${internal[2] ?? ''}`;
        }
        const titleAttr = title ? ` title="${escapeHtml(title)}"` : '';
        return `<a href="${escapeHtml(target)}"${titleAttr}>${text}</a>`;
      },
      code({ text, lang }) {
        const language = (lang ?? '').split(/\s+/)[0];
        const cls = language ? ` class="language-${escapeHtml(language)}"` : '';
        return `<pre><code${cls}>${escapeHtml(text)}</code></pre>\n`;
      },
      table(token) {
        const head = token.header
          .map((cell) => `<th>${this.parser.parseInline(cell.tokens)}</th>`)
          .join('');
        const rows = token.rows
          .map((row) => `<tr>${row.map((cell) => `<td>${this.parser.parseInline(cell.tokens)}</td>`).join('')}</tr>`)
          .join('\n');
        return `<div class="table-wrap"><table><thead><tr>${head}</tr></thead><tbody>\n${rows}\n</tbody></table></div>\n`;
      },
    },
  });
  return { html: marked.parse(body), headings };
}

export function loadPages(dir = CONTENT_DIR) {
  return readdirSync(dir)
    .filter((name) => name.endsWith('.md'))
    .map((name) => {
      const slug = name.slice(0, -3);
      const { meta, body } = parseFrontMatter(readFileSync(join(dir, name), 'utf8'), name);
      const { html, headings } = renderMarkdown(body, { slug });
      return { slug, ...meta, body, html, headings };
    })
    .sort((a, b) => a.order - b.order);
}

export const pageUrl = (page) => (page.slug === 'index' ? `${SITE_URL}docs/` : `${SITE_URL}docs/${page.slug}/`);

function sidebar(pages, current, rel) {
  const items = pages
    .filter((p) => p.slug !== 'index')
    .map((p) => {
      const href = p.slug === current.slug ? '#top' : `${rel.docs}${p.slug}/`;
      const active = p.slug === current.slug;
      const sub =
        active && p.headings.length
          ? `<ul>${p.headings.map((h) => `<li><a href="#${h.id}">${h.text}</a></li>`).join('')}</ul>`
          : '';
      return `<li${active ? ' class="active"' : ''}><a href="${href}">${escapeHtml(p.title)}</a>${sub}</li>`;
    })
    .join('\n');
  return `<nav class="side" aria-label="Documentation"><a class="side-home${current.slug === 'index' ? ' active' : ''}" href="${rel.docs}">Overview</a><ul>${items}</ul></nav>`;
}

export function renderPage(page, pages) {
  const isIndex = page.slug === 'index';
  const rel = isIndex
    ? { root: '../', docs: './', css: 'docs.css' }
    : { root: '../../', docs: '../', css: '../docs.css' };
  const url = pageUrl(page);
  const title = isIndex ? `${page.title} · ${SITE_NAME}` : `${page.title} · ${SITE_NAME} docs`;
  const ld = {
    '@context': 'https://schema.org',
    '@type': 'TechArticle',
    headline: page.title,
    description: page.description,
    url,
    inLanguage: 'en',
    isPartOf: { '@type': 'WebSite', name: SITE_NAME, url: SITE_URL },
    about: { '@type': 'SoftwareApplication', name: SITE_NAME, url: SITE_URL },
  };
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${escapeHtml(title)}</title>
<meta name="description" content="${escapeHtml(page.description)}">
<link rel="canonical" href="${url}">
<meta property="og:type" content="article">
<meta property="og:site_name" content="${SITE_NAME}">
<meta property="og:title" content="${escapeHtml(title)}">
<meta property="og:description" content="${escapeHtml(page.description)}">
<meta property="og:url" content="${url}">
<meta property="og:image" content="${SITE_URL}og.png">
<meta name="twitter:card" content="summary_large_image">
<meta name="twitter:title" content="${escapeHtml(title)}">
<meta name="twitter:description" content="${escapeHtml(page.description)}">
<meta name="twitter:image" content="${SITE_URL}og.png">
<link rel="stylesheet" href="${rel.css}">
<script type="application/ld+json">${JSON.stringify(ld)}</script>
</head>
<body>
<header class="top">
<a class="brand" href="${rel.root}">Affected Tests <span>Docs</span></a>
<nav class="links" aria-label="Site">
<a href="${rel.root}">Playground</a>
<a href="${rel.docs}" aria-current="page">Docs</a>
<a href="${PORTAL_URL}">Gradle Plugin</a>
<a href="${MAVEN_URL}">Maven Central</a>
<a href="${REPO_URL}">GitHub</a>
</nav>
</header>
<div class="layout">
${sidebar(pages, page, rel)}
<main id="top">
<article>
${page.html}
</article>
<footer class="page-foot">
<p>Try the settings on a real project in the <a href="${rel.root}">playground</a>. Found a mistake? <a href="${REPO_URL}/edit/master/website/content/${page.slug}.md">Edit this page on GitHub</a>.</p>
</footer>
</main>
</div>
</body>
</html>
`;
}

export function renderSitemap(pages) {
  const urls = [SITE_URL, ...pages.map(pageUrl)];
  return `<?xml version="1.0" encoding="UTF-8"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
${urls.map((u) => `<url><loc>${u}</loc></url>`).join('\n')}
</urlset>
`;
}

export function buildDocs({ contentDir = CONTENT_DIR, outDir = OUT_DIR } = {}) {
  const pages = loadPages(contentDir);
  const docsDir = join(outDir, 'docs');
  rmSync(docsDir, { recursive: true, force: true });
  mkdirSync(docsDir, { recursive: true });
  for (const page of pages) {
    const target = page.slug === 'index' ? docsDir : join(docsDir, page.slug);
    mkdirSync(target, { recursive: true });
    writeFileSync(join(target, 'index.html'), renderPage(page, pages));
  }
  writeFileSync(join(docsDir, 'docs.css'), readFileSync(join(contentDir, 'docs.css')));
  copyFileSync(DIAGRAM_SVG, join(docsDir, 'architecture.svg'));
  copyFileSync(DECISION_TREE_SVG, join(docsDir, 'decision-tree.svg'));
  writeFileSync(join(outDir, 'sitemap.xml'), renderSitemap(pages));
  return pages;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const pages = buildDocs();
  console.log(`docs: ${pages.length} pages written to public/docs`);
}
