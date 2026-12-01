import { mkdtempSync, existsSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterAll, describe, expect, it } from 'vitest';
import { CONTENT_DIR, SITE_URL, buildDocs, loadPages, parseFrontMatter, renderMarkdown, renderSitemap, slugify } from './docs.mjs';

const pages = loadPages();
const bySlug = new Map(pages.map((p) => [p.slug, p]));
const idsOf = (html) => new Set([...html.matchAll(/ id="([^"]+)"/g)].map((m) => m[1]));

describe('front matter', () => {
  it('requires title, description and order', () => {
    expect(() => parseFrontMatter('no front matter')).toThrow(/front matter/);
    expect(() => parseFrontMatter('---\ntitle: A\n---\nbody')).toThrow(/description/);
    expect(parseFrontMatter('---\ntitle: A\ndescription: B\norder: 3\n---\nbody').meta.order).toBe(3);
  });
});

describe('markdown rendering', () => {
  it('adds stable heading ids and de-duplicates them', () => {
    const { html, headings } = renderMarkdown('## Same\n\n## Same\n', { slug: 'x' });
    expect(html).toContain('id="same"');
    expect(html).toContain('id="same-1"');
    expect(headings.map((h) => h.id)).toEqual(['same', 'same-1']);
  });

  it('escapes code and rewrites page links relative to the page', () => {
    const fromPage = renderMarkdown('[a](configuration.md#path-buckets) `x` \n\n```java\nList<String> a;\n```', { slug: 'ci' }).html;
    expect(fromPage).toContain('href="../configuration/#path-buckets"');
    expect(fromPage).toContain('List&lt;String&gt; a;');
    const fromIndex = renderMarkdown('[a](ci.md) [b](index.md)', { slug: 'index' }).html;
    expect(fromIndex).toContain('href="./ci/"');
    expect(fromIndex).toContain('href="./"');
  });

  it('slugifies headings the way GitHub does', () => {
    expect(slugify('Spring and @Bean changes')).toBe('spring-and-bean-changes');
    expect(slugify('What is not covered')).toBe('what-is-not-covered');
  });
});

describe('content', () => {
  it('has an index and unique slugs and orders', () => {
    expect(bySlug.has('index')).toBe(true);
    expect(new Set(pages.map((p) => p.order)).size).toBe(pages.length);
  });

  it('keeps titles and descriptions search-friendly', () => {
    for (const page of pages) {
      expect(page.title.length, page.slug).toBeLessThanOrEqual(60);
      expect(page.description.length, page.slug).toBeGreaterThanOrEqual(70);
      expect(page.description.length, page.slug).toBeLessThanOrEqual(200);
    }
  });

  it('only links to pages and anchors that exist', () => {
    for (const page of pages) {
      for (const match of page.body.matchAll(/\]\(([a-z0-9-]+)\.md(#[\w-]+)?\)/g)) {
        const target = bySlug.get(match[1]);
        expect(target, `${page.slug} links to missing page ${match[1]}`).toBeTruthy();
        if (match[2]) {
          expect(idsOf(target.html).has(match[2].slice(1)), `${page.slug} -> ${match[1]}${match[2]}`).toBe(true);
        }
      }
    }
  });

  it('links in-page anchors to headings that exist', () => {
    for (const page of pages) {
      const ids = idsOf(page.html);
      for (const match of page.body.matchAll(/\]\(#([\w-]+)\)/g)) {
        expect(ids.has(match[1]), `${page.slug}#${match[1]}`).toBe(true);
      }
    }
  });

  it('never leaves stale facts behind', () => {
    const text = pages.map((p) => p.body).join('\n');
    expect(text).not.toMatch(/"version": ?3/);
    expect(text).not.toMatch(/four (discovery )?strategies/i);
    expect(text).not.toMatch(/Gradle 9\.3/);
    expect(text).not.toMatch(/this release/i);
  });
});

describe('build', () => {
  const out = mkdtempSync(join(tmpdir(), 'docs-'));
  afterAll(() => rmSync(out, { recursive: true, force: true }));

  it('writes one crawlable page per slug, the stylesheet, the diagram and a sitemap', () => {
    buildDocs({ contentDir: CONTENT_DIR, outDir: out });
    expect(existsSync(join(out, 'docs', 'index.html'))).toBe(true);
    expect(existsSync(join(out, 'docs', 'docs.css'))).toBe(true);
    expect(existsSync(join(out, 'docs', 'architecture.svg'))).toBe(true);
    expect(existsSync(join(out, 'docs', 'decision-tree.svg'))).toBe(true);
    for (const page of pages.filter((p) => p.slug !== 'index')) {
      const html = readFileSync(join(out, 'docs', page.slug, 'index.html'), 'utf8');
      expect(html).toContain(`<link rel="canonical" href="${SITE_URL}docs/${page.slug}/">`);
      expect(html).toContain('<meta property="og:title"');
      expect(html).toContain('<meta name="description"');
      const ld = /<script type="application\/ld\+json">(.*?)<\/script>/s.exec(html);
      expect(JSON.parse(ld[1]).headline).toBe(page.title);
      expect(html).toContain('href="https://central.sonatype.com/artifact/io.github.vedanthvdev/affected-tests-gradle"');
      expect(html).toContain('href="https://plugins.gradle.org/plugin/io.github.vedanthvdev.affectedtests"');
    }
    const sitemap = readFileSync(join(out, 'sitemap.xml'), 'utf8');
    expect(sitemap).toContain(`<loc>${SITE_URL}</loc>`);
    for (const page of pages) expect(sitemap).toContain(`<loc>${SITE_URL}docs/${page.slug === 'index' ? '' : `${page.slug}/`}</loc>`);
  });

  it('renders a sitemap for any page list', () => {
    expect(renderSitemap([{ slug: 'index' }])).toContain(`${SITE_URL}docs/`);
  });
});
