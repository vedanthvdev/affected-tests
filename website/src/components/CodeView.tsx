import { useMemo } from 'react';

const KEYWORDS = new Set([
  'package', 'import', 'public', 'private', 'protected', 'static', 'final', 'class', 'interface', 'extends',
  'implements', 'return', 'new', 'void', 'boolean', 'int', 'String', 'null', 'true', 'false', 'this', 'throws',
  'plugins', 'id', 'apply', 'dependencies', 'subprojects', 'include',
]);

type Token = { text: string; className?: string };

const TOKEN = /(\/\/.*$)|("(?:[^"\\]|\\.)*"|'(?:[^'\\]|\\.)*')|(@[A-Za-z_][\w.]*)|(\b\d[\d_.]*\b)|([A-Za-z_][\w-]*)/g;

function tokenise(line: string, language: string): Token[] {
  if (language === 'md') {
    return [{ text: line, className: line.startsWith('#') ? 'tok-type' : undefined }];
  }
  if (language === 'yml') {
    const key = /^(\s*)([\w.-]+)(:)(.*)$/.exec(line);
    if (key) {
      return [{ text: key[1] }, { text: key[2], className: 'tok-key' }, { text: key[3] }, { text: key[4], className: /^\s*\d/.test(key[4]) ? 'tok-num' : undefined }];
    }
    return [{ text: line }];
  }
  const out: Token[] = [];
  let last = 0;
  for (const match of line.matchAll(TOKEN)) {
    const index = match.index ?? 0;
    if (index > last) out.push({ text: line.slice(last, index) });
    const [text, comment, string, annotation, number, word] = match;
    let className: string | undefined;
    if (comment) className = 'tok-com';
    else if (string) className = 'tok-str';
    else if (annotation) className = 'tok-ann';
    else if (number) className = 'tok-num';
    else if (word && KEYWORDS.has(word)) className = 'tok-kw';
    else if (word && /^[A-Z]/.test(word)) className = 'tok-type';
    out.push({ text, className });
    last = index + text.length;
  }
  if (last < line.length) out.push({ text: line.slice(last) });
  return out;
}

export const languageOf = (path: string) =>
  path.endsWith('.yml') || path.endsWith('.yaml') ? 'yml' : path.endsWith('.md') ? 'md' : 'java';

export function CodeView({ path, content }: { path: string; content: string }) {
  const lines = useMemo(() => {
    const language = languageOf(path);
    return content.replace(/\n$/, '').split('\n').map((line) => tokenise(line, language));
  }, [path, content]);

  return (
    <div className="code" role="region" aria-label={`Source of ${path}`}>
      {lines.map((tokens, i) => (
        <span className="line" key={i}>
          <span className="ln">{i + 1}</span>
          {tokens.map((t, j) => (
            <span key={j} className={t.className}>
              {t.text}
            </span>
          ))}
        </span>
      ))}
    </div>
  );
}
