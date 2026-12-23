#!/usr/bin/env node
/*
 * TripBora Claude Code PreToolUse 안전장치.
 *
 * Bash·PowerShell·Monitor·MCP 도구가 실행하려는 명령과 파일 도구의 경로를 검사한다.
 *   - 차단: exit 2 + stderr 사유
 *   - 사용자 확인: exit 0 + permissionDecision "ask"
 *   - 통과: exit 0, 출력 없음 (이후 permissions 규칙이 그대로 적용된다)
 *
 * 입력을 읽지 못하거나 내부 오류가 나면 차단한다. 프로세스 자체가 실패하는 경우는
 * settings.json의 onFailure: "block"이 막는다.
 *
 * 명령 문자열을 정적으로 읽는 보조 장치이며 격리 경계가 아니다. 실행 중에 조립되는 명령,
 * 컴파일된 프로그램 내부의 동작은 볼 수 없다. 정책의 기준은 AGENTS.md다.
 */
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const RANK = { allow: 0, ask: 1, deny: 2 };
const MAX_DEPTH = 8;
const MAX_SCRIPT_BYTES = 512 * 1024;

const WHY = {
  db: 'DB 직접 접속과 SQL 실행은 금지되어 있습니다. 스키마 변경은 Flyway migration으로 작성하고 적용·조회는 사용자가 수행합니다.',
  gitWrite: 'Git commit/push와 이력 변경은 사용자가 직접 수행합니다. 필요한 명령은 텍스트로 제시하세요.',
  gitDiscard: '기존 변경사항을 폐기하거나 덮어쓸 수 있는 Git 명령은 금지되어 있습니다.',
  secret: '비밀 설정 파일에는 접근하지 않습니다. 값이 필요하면 사용자에게 확인하세요.',
  prod: '운영 환경 접근과 배포는 사용자가 직접 수행합니다.',
  data: 'DB 볼륨 등 기존 데이터를 제거할 수 있는 명령은 금지되어 있습니다.',
  opaque: '내용을 확인할 수 없는 명령입니다.',
  inline: '인라인 코드가 실행할 명령을 정적으로 확인할 수 없습니다.',
  program: 'Git이 외부 프로그램을 실행하게 하는 설정입니다.',
  path: '실행할 스크립트의 경로가 실행할 때 정해져 내용을 확인할 수 없습니다.',
};

/* ---------- 경로 ---------- */

const projectDir = path.resolve(toNative(process.env.CLAUDE_PROJECT_DIR || process.cwd()));

function toNative(p) {
  if (process.platform !== 'win32') return p;
  return p.replace(/^\/([a-zA-Z])(?=\/|$)/, '$1:');
}

function fold(p) {
  const s = p.replace(/\\/g, '/').replace(/\/+$/, '');
  return process.platform === 'win32' ? s.toLowerCase() : s;
}

function isInside(child, parent) {
  const c = fold(child);
  const p = fold(parent);
  return c === p || c.startsWith(`${p}/`);
}

function resolvePath(p, cwd) {
  return path.resolve(cwd, toNative(p));
}

const tempDirs = [os.tmpdir(), process.env.TEMP, process.env.TMP, process.env.TMPDIR, '/tmp']
  .filter(Boolean)
  .map((d) => path.resolve(toNative(d)));

/** 삭제·덮어쓰기 대상의 위치: scratch(재생성 가능) | git | root(주요 폴더) | project | tripbora | outside */
function locate(p, cwd) {
  if (/^\/tmp(\/|$)/.test(p)) return 'scratch';
  const abs = resolvePath(p, cwd);
  if (!isInside(abs, projectDir)) {
    if (tempDirs.some((d) => isInside(abs, d) && fold(abs) !== fold(d))) return 'scratch';
    return isInside(projectDir, abs) || /tripbora/i.test(abs) ? 'tripbora' : 'outside';
  }
  const rel = fold(abs).slice(fold(projectDir).length + 1);
  const parts = rel.split('/');
  if (parts[0] === '.git') return 'git';
  if (parts.length > 1 && ['build', 'out', '.gradle'].includes(parts[0])) return 'scratch';
  if (parts.length === 1 && ['build', 'out'].includes(parts[0])) return 'scratch';
  if (parts.length === 1) {
    try {
      if (rel === '' || fs.statSync(abs).isDirectory()) return 'root';
    } catch { /* 없는 경로는 아래에서 일반 파일로 다룬다 */ }
  }
  return 'project';
}

function isSecretPath(value) {
  if (!value || /\s/.test(value.trim())) return false;
  const s = value.trim().replace(/^@/, '').replace(/\\/g, '/');
  if (/appdata\/local\/tripbora-refactor\/?$/i.test(s)) return true;
  const base = s.split(/[/:]/).pop().toLowerCase();
  if (/^\.env[.\w-]*\.(example|sample|template|dist)$/.test(base)) return false;
  if (/^(process|import\.meta)\.env$/.test(base)) return false;
  return /^\.env([.*?].*)?$/.test(base)
    || /[\w*-]\.env$/.test(base)
    || /^application-local\b/.test(base)
    || /\.(pem|key|p12|pfx|jks|keystore)$/.test(base)
    || /^id_(rsa|dsa|ecdsa|ed25519)$/.test(base)
    || /^\.(credentials\.json|git-credentials|netrc|pgpass|my\.cnf|mylogin\.cnf)$/.test(base)
    || /^service-account.*\.json$/.test(base)
    || /\/\.codex\/auth\.json$/i.test(s);
}

/* ---------- 셸 구문 분해 ---------- */

/** text[start]가 '('일 때 짝이 맞는 ')'의 위치. 없으면 -1. */
function matchParen(text, start, esc) {
  let depth = 0;
  for (let i = start; i < text.length; i++) {
    const c = text[i];
    if (c === esc) { i++; continue; }
    if (c === "'") {
      const end = text.indexOf("'", i + 1);
      if (end < 0) return -1;
      i = end;
    } else if (c === '"') {
      i++;
      while (i < text.length && text[i] !== '"') {
        if (text[i] === esc) i++;
        else if (text[i] === '$' && text[i + 1] === '(') {
          i = matchParen(text, i + 1, esc);
          if (i < 0) return -1;
        }
        i++;
      }
      if (i >= text.length) return -1;
    } else if (c === '(') depth++;
    else if (c === ')' && --depth === 0) return i;
  }
  return -1;
}

function decodeAnsiC(s) {
  return s
    .replace(/\\x([0-9a-fA-F]{1,2})/g, (_, h) => String.fromCharCode(parseInt(h, 16)))
    .replace(/\\u([0-9a-fA-F]{1,4})/g, (_, h) => String.fromCharCode(parseInt(h, 16)))
    .replace(/\\([0-7]{1,3})/g, (_, o) => String.fromCharCode(parseInt(o, 8)))
    .replace(/\\n/g, '\n').replace(/\\t/g, '\t').replace(/\\(.)/g, '$1');
}

/** 큰따옴표 문자열이나 heredoc 본문에서 실행되는 $(...)와 `...`를 모은다. */
function collectSubstitutions(text, dialect, nested) {
  const esc = dialect === 'bash' ? '\\' : '`';
  for (let i = 0; i < text.length; i++) {
    if (text[i] === esc && dialect !== 'cmd') { i++; continue; }
    if (text[i] === '$' && text[i + 1] === '(' && dialect !== 'cmd') {
      const end = matchParen(text, i + 1, esc);
      if (end < 0) return false;
      nested.push(text.slice(i + 2, end));
      i = end;
    } else if (text[i] === '`' && dialect === 'bash') {
      const end = text.indexOf('`', i + 1);
      if (end < 0) return false;
      nested.push(text.slice(i + 1, end));
      i = end;
    }
  }
  return true;
}

/** expands에는 셸이 변수나 명령 치환을 확장해 실행 전에는 값을 알 수 없는 인자를 담는다. */
function newSegment(pipedFrom) {
  return { words: [], redirects: [], heredocs: [], expands: new Set(), call: false, pipedFrom };
}

/** 명령을 구분자 단위 segment로 나눈다. 따옴표가 맞지 않으면 null. */
function parse(text, dialect) {
  const bash = dialect === 'bash';
  const ps = dialect === 'powershell';
  const esc = bash ? '\\' : ps ? '`' : '^';
  const segments = [];
  const nested = [];
  const pending = [];
  let seg = newSegment(null);
  let word = null;
  let quoted = false;
  let redirect = null;
  let expands = false;

  const put = (s) => { word = (word ?? '') + s; };
  const endWord = () => {
    if (word === null) return;
    if (redirect) seg.redirects.push({ op: redirect, target: word });
    else seg.words.push({ v: word, quoted });
    if (expands) seg.expands.add(word);
    redirect = null;
    word = null;
    quoted = false;
    expands = false;
  };
  const expansionAt = (at) => dialect !== 'cmd' && ((text[at] === '$' && /[\w{(@*]/.test(text[at + 1] ?? '')) || (bash && text[at] === '`'));
  const endSegment = (piped = false) => {
    endWord();
    redirect = null;
    const used = seg.words.length || seg.redirects.length || pending.some((h) => h.seg === seg);
    if (used) segments.push(seg);
    seg = newSegment(piped ? (used ? seg : segments.at(-1) ?? null) : null);
  };

  let i = 0;
  while (i < text.length) {
    const c = text[i];
    const next = text[i + 1];

    if (c === esc) {
      if (next === '\r' && text[i + 2] === '\n') i += 3;
      else if (next === '\n') i += 2;
      else { put(next ?? ''); i += 2; }
      continue;
    }
    if (ps && c === '<' && next === '#') {
      const end = text.indexOf('#>', i + 2);
      if (end < 0) return null;
      i = end + 2;
      continue;
    }
    if (c === '#' && word === null && dialect !== 'cmd') {
      while (i < text.length && text[i] !== '\n') i++;
      continue;
    }
    if (ps && c === '@' && (next === '"' || next === "'") && /^\r?\n/.test(text.slice(i + 2, i + 4))) {
      const rest = text.slice(i + 2);
      const end = rest.search(new RegExp(`\\n${next}@`));
      if (end < 0) return null;
      const body = rest.slice(0, end).replace(/^\r?\n/, '');
      if (next === '"' && !collectSubstitutions(body, dialect, nested)) return null;
      if (word === null) quoted = true;
      put(body);
      i += 2 + end + 3;
      continue;
    }
    if (bash && c === '$' && next === "'") {
      let end = i + 2;
      while (end < text.length && text[end] !== "'") end += text[end] === '\\' ? 2 : 1;
      if (end >= text.length) return null;
      put(decodeAnsiC(text.slice(i + 2, end)));
      i = end + 1;
      continue;
    }
    if (c === "'" && dialect !== 'cmd') {
      let end = text.indexOf("'", i + 1);
      while (ps && end >= 0 && text[end + 1] === "'") end = text.indexOf("'", end + 2);
      if (end < 0) return null;
      if (word === null) quoted = true;
      put(ps ? text.slice(i + 1, end).replace(/''/g, "'") : text.slice(i + 1, end));
      i = end + 1;
      continue;
    }
    if (c === '"') {
      if (word === null) quoted = true;
      let j = i + 1;
      let out = '';
      while (j < text.length) {
        if (text[j] === '"') {
          if (ps && text[j + 1] === '"') { out += '"'; j += 2; continue; }
          break;
        }
        if (text[j] === esc && dialect !== 'cmd') {
          if (bash && !'$`"\\\n'.includes(text[j + 1] ?? '')) { out += '\\'; j++; continue; }
          if (text[j + 1] !== '\n') out += text[j + 1] ?? '';
          j += 2;
          continue;
        }
        if (expansionAt(j)) expands = true;
        if (text[j] === '$' && text[j + 1] === '(' && dialect !== 'cmd') {
          const end = matchParen(text, j + 1, esc);
          if (end < 0) return null;
          nested.push(text.slice(j + 2, end));
          out += '$()';
          j = end + 1;
          continue;
        }
        if (bash && text[j] === '`') {
          const end = text.indexOf('`', j + 1);
          if (end < 0) return null;
          nested.push(text.slice(j + 1, end));
          out += '$()';
          j = end + 1;
          continue;
        }
        out += text[j++];
      }
      if (j >= text.length) return null;
      put(out);
      i = j + 1;
      continue;
    }
    if (expansionAt(i)) expands = true;
    if (c === '$' && next === '(' && dialect !== 'cmd') {
      const end = matchParen(text, i + 1, esc);
      if (end < 0) return null;
      nested.push(text.slice(i + 2, end));
      put('$()');
      i = end + 1;
      continue;
    }
    if (c === '$' && next === '{' && dialect !== 'cmd') {
      const end = text.indexOf('}', i);
      if (end < 0) return null;
      put(text.slice(i, end + 1));
      i = end + 1;
      continue;
    }
    if (bash && c === '`') {
      const end = text.indexOf('`', i + 1);
      if (end < 0) return null;
      nested.push(text.slice(i + 1, end));
      put('$()');
      i = end + 1;
      continue;
    }
    if (bash && text.startsWith('<<<', i)) {
      endWord();
      redirect = '<<<';
      i += 3;
      continue;
    }
    if (bash && c === '<' && next === '<') {
      const m = /^<<(-?)[ \t]*(\\?)(['"]?)([\w.-]+)\3/.exec(text.slice(i));
      if (!m) return null;
      endWord();
      pending.push({ seg, delimiter: m[4], dash: !!m[1], literal: !!(m[2] || m[3]) });
      i += m[0].length;
      continue;
    }
    if (c === '<' || c === '>') {
      if (word !== null && /^(\d+|\*)$/.test(word) && !quoted) word = null;
      endWord();
      let op = c;
      i++;
      if (text[i] === c) { op += c; i++; }
      if (text[i] === '|') i++;
      const dup = /^&(\d+|-)/.exec(text.slice(i));
      if (dup) { i += dup[0].length; continue; }
      if (text[i] === '&') i++;
      if (text[i] !== '(') redirect = op;
      else if (bash && op === '<') seg.procsub = true; // <(...)
      else if (bash) { // >(...): 안쪽 명령이 바깥 명령의 출력을 표준 입력으로 받는다.
        const outer = seg;
        endSegment();
        seg = newSegment(outer);
        i++;
      }
      continue;
    }
    if (c === '&') {
      if (bash && next === '>') { i++; continue; }
      if (next === '&') { endSegment(); i += 2; continue; }
      if (ps && word === null && seg.words.every((w) => w.v === '=' || w.v.startsWith('$'))) {
        seg.call = true;
        i++;
        continue;
      }
      endSegment();
      i++;
      continue;
    }
    if (c === '|') {
      if (next === '|') { endSegment(); i += 2; continue; }
      endSegment(true);
      i += next === '&' ? 2 : 1;
      continue;
    }
    if (c === '\n') {
      endSegment();
      i++;
      while (pending.length) {
        const h = pending.shift();
        const lines = [];
        let closed = false;
        while (i < text.length) {
          let eol = text.indexOf('\n', i);
          if (eol < 0) eol = text.length;
          const line = text.slice(i, eol).replace(/\r$/, '');
          i = eol + 1;
          if ((h.dash ? line.replace(/^\t+/, '') : line) === h.delimiter) { closed = true; break; }
          lines.push(line);
        }
        if (!closed && lines.length === 0) return null;
        const body = lines.join('\n');
        h.seg.heredocs.push(body);
        if (!h.literal && /(^|[^\\])(\$[\w{(@*]|`)/.test(body)) h.seg.expands.add(body);
        if (!h.literal && !collectSubstitutions(body, dialect, nested)) return null;
      }
      continue;
    }
    if (c === ';' || c === '(' || c === ')') {
      if (c === ';' && dialect === 'cmd') { endWord(); i++; continue; }
      // `& (식)`과 `. (식)`은 괄호 안의 결과를 경로로 실행한다.
      if (ps && c === '(' && word === null && (seg.call ? !seg.words.length : seg.words.length === 1 && seg.words[0].v === '.' && !seg.words[0].quoted)) put('$()');
      endSegment();
      i++;
      continue;
    }
    if (ps && (c === '{' || c === '}')) { endSegment(); i++; continue; }
    if (/\s/.test(c)) { endWord(); i++; continue; }
    put(c);
    i++;
  }
  endSegment();
  return { segments, nested };
}

/* ---------- 명령 판정 ---------- */

const DB_CLIENT = /^(mysql|mariadb)([-_a-z0-9.]*)$|^(mycli|usql|psql|sqlcmd|dbeaver(-cli)?|mysqlworkbench|flyway|liquibase)$/;
const SHELLS = new Set(['bash', 'sh', 'zsh', 'dash', 'ksh']);
const POWERSHELLS = new Set(['powershell', 'pwsh']);
/** 인터프리터 이름(버전 숫자 제외)과 검사 규칙. other는 인라인 코드를 항상 사용자에게 묻는다. */
const INTERPRETERS = {
  python: 'python', pythonw: 'python', pypy: 'python', py: 'python', ipython: 'python', perl: 'perl', ruby: 'ruby', irb: 'ruby', jruby: 'ruby',
  php: 'other', deno: 'other', bun: 'other', lua: 'other', luajit: 'other', tclsh: 'other', wish: 'other', expect: 'other', julia: 'other',
  rscript: 'other', groovy: 'other', jshell: 'other', osascript: 'other', elixir: 'other', scala: 'other', ghc: 'other',
};
const LIT = String.raw`(?:'(?:\\.|[^'\\\n])*'|"(?:\\.|[^"\\\n])*")`;
const LITS = String.raw`${LIT}(?:\s*,\s*${LIT})*`;
const PERL_RUBY_CALL = (names) => new RegExp(String.raw`(?<![\w.:&])(?:${names})\s*(?:\(\s*(${LITS})\s*\)|\s(${LITS})\s*(?=[;}]|$))`, 'g');
/**
 * 언어별 규칙.
 *   flag   인라인 코드를 받는 옵션. 붙여 쓴 코드는 첫 번째 그룹이다.
 *   drop   외부 명령과 무관하지만 runs에 걸리는 표현
 *   calls  명령이 문자열 상수로만 적힌 실행. 그 명령을 직접 판정하고 코드에서 지운다.
 *   runs   외부 명령을 실행하거나 코드를 동적으로 만드는 표현. 지우고 남은 코드에 있으면 사용자에게 묻는다.
 */
const LANGUAGES = {
  python: {
    flag: /^-[bBdEhiIOPqRsSuvVx]*c([\s\S]*)$/,
    drop: [/(^|[;\n])[ \t]*import\s+[\w.]+(?:\s*,\s*[\w.]+)*[ \t]*(?=[;\n]|$)/g, /\bplatform\.system\(\)/g],
    calls: [new RegExp(String.raw`\b(?:subprocess\.(?:run|call|check_call|check_output|Popen|getoutput|getstatusoutput)|os\.(?:system|popen))\(\s*(?:\[\s*(${LITS})\s*,?\s*\]\s*(?=[,)])|(${LIT})\s*(?=\)|,\s*\w+\s*=))`, 'g')],
    runs: (s) => /\w*subprocess\w*|\.[\s\\]*(system|popen\w*|spawn\w*|exec[lv]\w*|posix_spawn\w*|startfile|fork\w*)\b|\b(eval|exec|getattr|globals|locals|vars|breakpoint)\s*\(|(?<!\bre\.)\bcompile\s*\(|\b(importlib|ctypes|cffi|runpy|pty|pexpect|plumbum|pygit2|dulwich|attrgetter|methodcaller|pickle|marshal|executable)\b|\bcode\.\s*[iI]nteract|\bgit\.(Repo|Git|cmd)\b|__(?!(name|version|file|doc|main|init)__)\w+__|\bfrom\s+(os|posix|nt)\s+import\b[^;\n]*(\*|system|popen|exec|spawn)/.test(s),
  },
  perl: {
    flag: /^-[acdfgnpstuvwlACDLOSTUWX0-9]*[eE]([\s\S]*)$/,
    interpolates: true,
    calls: [PERL_RUBY_CALL('system|exec'), /`([^`]*)`/g],
    runs: (s) => /`|(?<!\/)\b(qx|system|exec)\b(?!\/)|\b(syscall|readpipe|open[23]|IPC|fork)\b|\beval\b(?!\s*\{)|\b(do|require)\s*(\(\s*)?['"$]|\bopen\b[^;]*\||\bopen\s*\(?[^,;]+,\s*[^,;]*\$[^,;]*([;)]|$)|(?<!&)&(?!&)\s*[{$]|->\s*[({]?\$|[/}|#!,][a-z]*ee[a-z]*(?=\s*([;})]|$))/.test(s),
  },
  ruby: {
    flag: /^-[acdlnpsSUvwWh0-7y]*e([\s\S]*)$/,
    interpolates: true,
    calls: [PERL_RUBY_CALL('system|exec|spawn'), /`([^`]*)`/g],
    runs: (s) => /`|%x|(?<!\/)\b(system|exec|spawn)\b(?!\/)|\b(popen\w*|capture2e?|capture3|pipeline\w*|syscall|fork|Open3|PTY|eval|instance_eval|class_eval|module_eval|instance_exec|send|public_send|__send__|method|const_get|binding|Fiddle)\b|(?<![.\w])load\b|(?<![.\w])open\b(?!\s*\(?\s*(['"])[^'"|#]*\3\s*[,)])|\bIO\.\w+\s*\(?\s*(['"]\s*\||[^'"\s(])/.test(s),
  },
  awk: {
    calls: [
      new RegExp(String.raw`\bsystem\s*\(\s*(${LIT})\s*\)`, 'g'),
      new RegExp(String.raw`(?<=[;{(\n]\s*|^\s*)(${LIT})\s*\|&?\s*getline\b`, 'g'),
      new RegExp(String.raw`\|&?\s*(${LIT})(?=\s*(?:[;}\n]|$))`, 'g'),
    ],
    // `|`는 정규식과 문자열에도 쓰이므로 print 뒤의 파이프만 본다. 구분자로 쓰인 문자열은 비우고 확인한다.
    runs: (s) => /\bsystem\s*\(|(?<!\|)\|&?\s*getline\b|@\s*\w+\s*\(|@(load|include)\b/.test(s)
      || /\bprintf?\b[^;}\n]*(?<!\|)\|(?!\|)/.test(s.replace(/"(?:\\.|[^"\\\n])*"/g, (m) => (/[{};]|\bprintf?\b/.test(m) ? m : '""'))),
  },
  other: { flag: /^(?:-[np]?[eEcprBRF]|--(?:eval|print|execute|run|process-\w+)(?:=|$))([\s\S]*)$/, calls: [], runs: () => true },
};
/** 코드나 다른 스크립트를 실행하는 Python 표준 모듈. */
const PYTHON_RUNNERS = /^(timeit|code|pdb|trace|cProfile|profile|runpy|idlelib|doctest|asyncio)$/;
const SCRIPT_LANGUAGES = { pl: 'perl', pm: 'perl', rb: 'ruby', awk: 'awk' };

/** 'gi'+'t', 'gi'.'t', 'gi' 't'처럼 나눠 적은 문자열 상수를 잇는다. */
function joinLiterals(code) {
  return code.replace(/['"`]\s{0,200}[+.]?\s{0,200}['"`]/g, '');
}

function languageOf(name) {
  const base = name.replace(/[\d.]+$/, '');
  return Object.hasOwn(INTERPRETERS, base) ? INTERPRETERS[base] : null;
}
const SEARCHERS = new Set(['grep', 'egrep', 'fgrep', 'rg', 'ag', 'findstr', 'select-string', 'sls', 'sed', 'awk']);
/** 파일 내용을 읽지 않고 이름·존재만 다루거나 인자를 그대로 출력하는 명령. */
const NAME_ONLY = new Set(['ls', 'dir', 'gci', 'get-childitem', 'test', '[', '[[', 'stat', 'test-path', 'echo', 'printf',
  'write-output', 'write-host', 'basename', 'dirname', 'realpath', 'resolve-path', 'split-path', 'join-path', 'file']);
const KEYWORDS = new Set(['do', 'then', 'else', 'elif', 'if', 'while', 'until', '!', '{', '}', 'coproc', 'return',
  'try', 'catch', 'finally', 'elseif', 'foreach']);
/** 뒤의 명령을 대신 실행하는 래퍼와, 값을 따로 받는 옵션. xargs의 짧은 옵션은 xargsOption이 읽는다. */
const WRAPPERS = {
  env: ['-u', '-C', '--unset', '--chdir'], sudo: ['-u', '-g', '--user', '--group'], nohup: [], time: ['-o', '-f', '--output', '--format'],
  nice: ['-n', '--adjustment'], ionice: ['-c', '-n', '--class', '--classdata'], stdbuf: ['-i', '-o', '-e', '--input', '--output', '--error'],
  timeout: ['-s', '-k', '--signal', '--kill-after'],
  xargs: ['--arg-file', '--delimiter', '--max-args', '--max-procs', '--max-chars', '--process-slot-var'],
  parallel: ['-j', '-a', '-N', '-I', '--jobs', '--arg-file', '--max-args', '--colsep', '--delay', '--timeout'],
  setsid: [], watch: ['-n', '--interval'], winpty: [],
  command: [], builtin: [], exec: ['-a'], wsl: ['-d', '-u', '-e', '--exec'], doas: ['-u'],
  flock: ['-w', '-E', '--timeout', '--wait', '--conflict-exit-code'], busybox: [], noglob: [],
};
const STDIN_FILE = /^(-|\/dev\/(stdin|fd\/0)|\/proc\/self\/fd\/0)$/;
const DELETERS = new Set(['rm', 'rmdir', 'unlink', 'shred', 'truncate', 'remove-item', 'ri', 'del', 'erase', 'rd', 'clear-content', 'clc']);
const PS_VALUE_PARAMS = /^-(filter|include|exclude|erroraction|ea|encoding|value|itemtype|type|name|stream|width|warningaction)$/i;

function commandName(v) {
  return v.replace(/\\/g, '/').split('/').pop().toLowerCase().replace(/\.(exe|cmd|bat|com)$/, '');
}

function isOption(v) {
  return /^-/.test(v);
}

/** 변수, PowerShell splatting, 중괄호 확장처럼 실행할 때 다른 인자로 바뀌는 값. */
function isUnresolved(v) {
  return /\$|^@\w|\{.*(,|\.\.)/.test(v);
}

/** 변수, 명령 치환, 와일드카드가 들어 있어 실행 전에는 어떤 파일인지 알 수 없는 경로. */
function isDynamicPath(v) {
  return isUnresolved(v) || /%\w+%|[*?]|\[[^\]]+\]/.test(v);
}

/** `~`와 Git Bash의 `/tmp`를 실제 폴더로 바꾼다. */
function expandHome(p) {
  if (/^~(?=[\\/]|$)/.test(p)) return path.join(os.homedir(), p.slice(1));
  if (process.platform === 'win32' && /^\/tmp\//.test(p)) return path.join(os.tmpdir(), p.slice(5));
  return p;
}

/** 값을 따로 받는 인터프리터 옵션. 바로 뒤의 인자는 스크립트가 아니다. */
const NODE_VALUED = /^(-C|--conditions|--title|--env-file|--test-(name-pattern|skip-pattern|reporter|reporter-destination|concurrency|timeout|shard|coverage-\w+))$/;
const NODE_PRELOAD = /^(-r|--require|--import|--loader|--experimental-loader)$/;
const LANGUAGE_VALUED = {
  python: /^(-[WX]|--check-hash-based-pycs)$/, perl: /^-I$/, ruby: /^-[rICE]$/, other: /^-[rdcl]$/,
};

/** xargs의 짧은 옵션과 치환 문자열. 차지하는 인자 수(width)와 치환 문자열(token)을 돌려준다. */
function xargsOption(a, next) {
  const valued = /^-[0rtxpo]*([dInPLsEa])([\s\S]*)$/.exec(a);
  if (valued) return { width: valued[2] ? 1 : 2, token: valued[1] === 'I' ? valued[2] || next : null };
  const replace = /^(?:-[0rtxpo]*i|--replace(?:=|$))([\s\S]*)$/.exec(a);
  return replace ? { width: 1, token: replace[1] || '{}' } : null;
}

class Guard {
  constructor(cwd) {
    this.cwd = cwd;
    this.level = 'allow';
    this.reason = '';
    this.scanned = new Set();
    /** 이 명령 안에서 설정한 환경변수. Git이 실행할 프로그램을 정하는 변수를 확인하는 데 쓴다. */
    this.env = {};
    /** `cd "$DIR"`처럼 현재 폴더를 알 수 없게 된 상태. */
    this.cwdUnknown = false;
  }

  add(level, what, why) {
    if (RANK[level] > RANK[this.level]) {
      this.level = level;
      this.reason = `${what}: ${why}`;
    }
  }

  deny(what, why) { this.add('deny', what, why); }

  ask(what, why) { this.add('ask', what, why); }

  text(text, dialect, depth = 0) {
    if (depth > MAX_DEPTH) return this.deny('중첩 명령', WHY.opaque);
    const parsed = parse(text, dialect);
    if (!parsed) return this.unparsed(text);
    if (dialect === 'powershell' && /::Start\s*\(|WScript\.Shell|Win32_Process/i.test(text)) this.code(text, true, depth);
    for (const n of parsed.nested) this.text(n, dialect, depth + 1);
    for (const s of parsed.segments) this.segment(s, dialect, depth);
  }

  /** 구문을 해석하지 못한 명령은 위험 단어가 있으면 차단하고 나머지는 사용자에게 묻는다. */
  unparsed(text) {
    if (/\b(mysql\w*|mariadb\w*)\b/i.test(text)) return this.deny('해석할 수 없는 명령', WHY.db);
    if (/\bgit\b[\s\S]*\b(commit|push|reset|restore|clean|checkout|stash|rebase)\b/i.test(text)) {
      return this.deny('해석할 수 없는 명령', WHY.gitDiscard);
    }
    this.ask('해석할 수 없는 명령', '따옴표나 heredoc 구문을 확인하세요.');
  }

  segment(seg, dialect, depth) {
    const ps = dialect === 'powershell';
    let words = seg.words;
    const env = {};
    for (;;) {
      const first = words[0]?.v;
      if (first === undefined) break;
      const assign = !ps && /^([A-Za-z_]\w*)\+?=([\s\S]*)$/.exec(first);
      if (assign) {
        env[assign[1]] = assign[2];
        if (isSecretPath(assign[2])) this.deny(assign[2], WHY.secret);
        words = words.slice(1);
      } else if (ps && /^(\[[\w.[\]]+\])?\$[\w:.{}]+$/.test(first) && /^[+]?=$/.test(words[1]?.v ?? '')) {
        const variable = /^\$\{?env:(\w+)\}?$/i.exec(first);
        if (variable) this.env[variable[1].toUpperCase()] = words[2]?.v ?? '';
        words = words.slice(2);
      } else if (ps && /^\$[\w:.]+=./.test(first)) {
        const variable = /^\$env:(\w+)=([\s\S]*)$/i.exec(first);
        if (variable) this.env[variable[1].toUpperCase()] = variable[2];
        words = [{ ...words[0], v: first.replace(/^\$[\w:.]+=/, '') }, ...words.slice(1)];
      } else if (!ps && first === '.') {
        words = [{ v: 'source', quoted: false }, ...words.slice(1)];
        break;
      } else if (!words[0].quoted && (KEYWORDS.has(first.toLowerCase()) || first === '.')) {
        if (first === '.') seg.call = true; // PowerShell의 dot-source도 뒤의 값을 실행한다.
        words = words.slice(1);
      } else break;
    }
    Object.assign(this.env, env);
    this.redirects(seg, words);
    if (!words.length) return;
    // PowerShell에서 따옴표로 시작하는 값은 & 없이는 실행되지 않는 식이다.
    if (ps && !seg.call && words[0].quoted) {
      for (const w of words) if (isSecretPath(w.v)) this.deny(w.v, WHY.secret);
      return;
    }
    const brace = !ps && !words[0].quoted && /^\{([^{}\s]+,[^{}\s]+)\}$/.exec(words[0].v);
    const list = brace ? [...brace[1].split(','), ...words.slice(1).map((w) => w.v)] : words.map((w) => w.v);
    this.command(list, { seg, dialect, depth, env });
  }

  redirects(seg, words) {
    for (const { op, target } of seg.redirects) {
      if (op === '<<<') continue;
      if (isSecretPath(target)) this.deny(target, WHY.secret);
      if (op !== '>' || /^(\/dev\/|\$null$|nul$)/i.test(target)) continue;
      const fromGit = words[0] && commandName(words[0].v) === 'git';
      this.overwrite(target, fromGit);
    }
  }

  overwrite(target, fromGit = false) {
    if (target.includes('$')) return;
    const where = locate(target, this.cwd);
    if (where === 'scratch') return;
    if (where === 'git') return this.deny(target, WHY.gitDiscard);
    if (!fs.existsSync(resolvePath(target, this.cwd))) return;
    if (fromGit) this.deny(`Git 출력으로 ${target} 덮어쓰기`, WHY.gitDiscard);
    else this.ask(`${target} 덮어쓰기`, '이미 있는 파일입니다. 커밋되지 않은 변경이 사라질 수 있습니다.');
  }

  command(w, ctx) {
    const name = commandName(w[0]);
    const args = w.slice(1);
    const { depth, dialect } = ctx;
    if (depth > MAX_DEPTH) return this.deny('중첩 명령', WHY.opaque);
    const inner = { ...ctx, depth: depth + 1 };

    if (isSecretPath(w[0])) this.deny(w[0], WHY.secret);
    this.secrets(name, args);

    if (name.includes('$')) {
      if (dialect === 'powershell' && !ctx.seg.call) return;
      if (gitVerdict(args)?.[0] === 'deny') return this.deny(`${w[0]} ${args[0]}`, WHY.gitWrite);
      return this.ask(w[0], '실행 대상이 변수로 정해져 미리 확인할 수 없습니다.');
    }
    if (DB_CLIENT.test(name)) return this.deny(name, WHY.db);
    if (name === 'git' || /^git-(?!bash|lfs|gui|cmd)/.test(name)) {
      return this.git(name === 'git' ? args : [name.slice(4), ...args], inner);
    }
    if (Object.hasOwn(WRAPPERS, name)) return this.wrapper(name, args, inner);
    if (SHELLS.has(name)) return this.shell(args, inner);
    if (POWERSHELLS.has(name)) return this.powershell(args, inner);
    if (name === 'node') return this.node(args, ctx);
    if (languageOf(name)) return this.interpreter(languageOf(name), args, ctx);
    if (/^[gmno]?awk$/.test(name)) this.awk(args, ctx);
    if (/^g?sed$/.test(name)) this.sed(args, ctx);
    if (DELETERS.has(name)) return this.remove(name, args);

    switch (name) {
      case 'cmd': {
        const at = args.findIndex((a) => /^\/{1,2}[ck]$/i.test(a));
        if (at >= 0) this.text(args.slice(at + 1).join(' '), 'cmd', depth + 1);
        else this.stdinScript(inner, 'cmd');
        return;
      }
      case 'eval': case 'iex': case 'invoke-expression': case 'invoke-command': case 'icm': {
        const code = args.filter((a) => !/^-(command|scriptblock)$/i.test(a)).join(' ');
        if (code.includes('$') || (!code && ctx.seg.pipedFrom)) this.ask(name, WHY.opaque);
        return this.text(code, dialect, depth + 1);
      }
      case 'start-process': case 'saps': case 'start': {
        const list = args.filter((a) => a && !/^-(filepath|argumentlist|args|wait|nonewwindow|passthru)$/i.test(a) && !/^\/\w+$/.test(a))
          .flatMap((a) => a.split(/[,\s]+/)).filter(Boolean);
        // 값을 받는 옵션이 앞에 있으면 실행 대상이 뒤로 밀린다.
        const git = list.findIndex((a) => commandName(a) === 'git');
        if (list.length) this.command(git > 0 ? list.slice(git) : list, { ...inner, seg: { ...ctx.seg, call: true } });
        return;
      }
      case 'export': case 'declare': case 'typeset': case 'set':
        for (const a of name === 'set' ? [args.join(' ').replace(/^"|"$/g, '')] : args) {
          const m = /^(\w+)=([\s\S]*)$/.exec(a);
          if (m) this.env[m[1]] = m[2];
        }
        return;
      case 'alias': case 'set-alias': case 'sal': case 'new-alias': case 'nal': case 'doskey': {
        const hit = args.flatMap((a) => a.split(/[=\s]+/)).map(commandName)
          .find((a) => a === 'git' || a === 'docker' || DB_CLIENT.test(a));
        if (hit) this.deny(`${name} ${hit}`, '보호 대상 명령에 별칭을 만들 수 없습니다.');
        return;
      }
      case 'find': {
        for (let i = 0; i < args.length; i++) {
          if (/^-(exec|execdir|ok|okdir)$/.test(args[i])) {
            const program = commandName(args[i + 1] ?? '');
            const runner = program === 'node' || languageOf(program) || SHELLS.has(program) || POWERSHELLS.has(program);
            // 셸과 인터프리터에 넘기는 {}는 찾은 파일을 실행하므로 알 수 없는 경로로 다룬다.
            this.command(args.slice(i + 1).flatMap((a) => (a !== '{}' ? [a] : runner ? ['$()'] : [])), inner);
          }
          if (args[i] === '-delete') this.remove('find -delete', args.filter((a, j) => j < i && !isOption(a)).slice(0, 1));
        }
        return;
      }
      case 'source':
        if (!args[0] || STDIN_FILE.test(args[0])) this.stdinScript(inner, 'bash');
        else this.script(args[0], 'bash', depth);
        return;
      case 'cd': case 'pushd': case 'set-location': case 'sl': case 'chdir': case 'push-location': {
        const to = args.find((a) => !isOption(a));
        if (!to) return;
        if (isDynamicPath(to)) this.cwdUnknown = true;
        else {
          const target = expandHome(to);
          if (path.isAbsolute(toNative(target))) this.cwdUnknown = false;
          this.cwd = resolvePath(target, this.cwd);
        }
        return;
      }
      case 'docker': case 'docker-compose': case 'podman':
        return this.docker(name === 'docker-compose' ? ['compose', ...args] : args, inner);
      case 'gradle': case 'gradlew': return this.gradle(args);
      case 'java': case 'javaw': {
        if (args.some((a) => /backfill/i.test(a))) this.deny('backfill 실행', WHY.db);
        else if (args.some((a) => a === '-jar' || /^com\.tripbora/.test(a))) this.ask('Java 애플리케이션 실행', '앱 기동은 Flyway를 적용할 수 있습니다.');
        return;
      }
      case 'gh': return this.github(args);
      case 'curl': case 'wget': case 'invoke-webrequest': case 'iwr': case 'invoke-restmethod': case 'irm':
        return this.http(name, args);
      case 'ssh': case 'scp': case 'sftp': case 'cloudflared': case 'wrangler':
        return this.deny(name, WHY.prod);
      case 'gcloud': case 'aws': case 'az': case 'kubectl': case 'terraform': case 'vercel': case 'netlify': case 'rsync':
        return this.ask(name, '외부 서비스나 원격 환경에 영향을 줄 수 있습니다.');
      case 'su': case 'script': case 'npx': case 'npm': case 'pnpm': case 'yarn':
        args.forEach((a, i) => {
          const call = /^(?:-[a-z]*c|--(?:command|call)(?:=([\s\S]*))?)$/.exec(a);
          if (call) this.text(call[1] ?? args[i + 1] ?? '', 'bash', depth + 1);
        });
        if (args.includes('publish')) this.ask(`${name} publish`, '외부 레지스트리에 게시합니다.');
        return;
      case 'patch':
        if (args.some((a) => /^(-R|--reverse)$/.test(a))) return this.deny('patch -R', WHY.gitDiscard);
        return this.ask('patch', '작업 트리 파일을 변경합니다.');
      case 'sed': case 'awk':
        if (args.some((a) => /^(-i|--in-place|-[a-zA-Z]*i$)/.test(a)) && !args.filter((a) => !isOption(a)).slice(1).every((a) => locate(a, this.cwd) === 'scratch')) {
          this.ask(`${name} -i`, '파일을 일괄 치환합니다. 프로젝트 규칙은 직접 편집을 우선합니다.');
        }
        return;
      case 'cp': case 'mv': case 'copy-item': case 'cpi': case 'copy': case 'move-item': case 'mi': case 'move': case 'install':
        return this.copy(name, args);
      case 'tee': case 'tee-object':
        if (!args.some((a) => /^(-a|--append|-append)$/i.test(a))) for (const a of args) if (!isOption(a)) this.overwrite(a);
        return;
      case 'set-content': case 'sc': case 'out-file': {
        const target = positional(args)[0];
        if (target && !args.some((a) => /^-append$/i.test(a))) this.overwrite(target);
        return;
      }
      default:
        if (/\.(sh|bash|ps1|psm1)$/.test(name)) this.script(w[0], name.includes('.ps') ? 'powershell' : 'bash', depth);
        else if ((/\$/.test(w[0]) && (dialect !== 'powershell' || ctx.seg.call)) || /%\w+%/.test(w[0])) this.ask(w[0], WHY.path);
    }
  }

  secrets(name, args) {
    if (NAME_ONLY.has(name)) return;
    if (name === 'find' && !args.some((a) => /^-(exec|execdir|ok|okdir|delete)$/.test(a))) return;
    if (name === 'git' && args.some((a) => /^(check-ignore|ls-files|status)$/.test(a))) return;
    let skipPattern = SEARCHERS.has(name) && !args.some((a) => /^(-e|--regexp|-f|-pattern)$/i.test(a));
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      if (/^(-e|--regexp|-pattern|--env-file|--exclude|--exclude-dir|--glob-exclude)$/i.test(a)) { i++; continue; }
      if (isOption(a)) {
        const m = /^(--?[\w-]+)=(.+)$/.exec(a);
        if (m && !/^--(exclude|env-file)/.test(m[1]) && isSecretPath(m[2])) this.deny(m[2], WHY.secret);
        continue;
      }
      if (skipPattern) { skipPattern = false; continue; }
      for (const part of a.split(/,|=(?=@)/)) if (isSecretPath(part)) this.deny(part, WHY.secret);
    }
  }

  git(args, ctx) {
    if (Object.entries(this.env).some(([k, v]) => k.startsWith('GIT_CONFIG') && /alias\./i.test(v))) this.deny('GIT_CONFIG alias', WHY.gitWrite);
    const verdict = gitVerdict(args, ctx.appended);
    if (verdict) this.add(verdict[0], `git ${verdict[1]}`, verdict[2]);
    this.gitPrograms(args, ctx.depth);
    const at = args.findIndex((a) => a === 'foreach');
    if (at >= 0 && args.includes('submodule')) this.text(args.slice(at + 1).filter((a) => !isOption(a)).join(' '), 'bash', ctx.depth);
  }

  /** Git이 대신 실행하는 프로그램(설정, 환경변수, 옵션)을 찾는다. 값도 명령으로 판정하고 사용자에게 묻는다. */
  gitPrograms(args, depth) {
    const program = (label, value = '') => {
      const command = value.replace(/^\s*(!|ext::)/i, '');
      // Git 원격 접속용 ssh 설정은 운영 서버 접속이 아니므로 확인만 받는다.
      const transport = /^(\S*[\\/])?ssh(\.exe)?(\s[^;&|`$()<>\n]*)?$/i.test(command) && !/\bgit\s/i.test(command);
      if (command && !transport) this.text(command, 'bash', depth + 1);
      this.ask(`git ${label}`, WHY.program);
    };
    // 값을 모르면 value는 undefined다.
    const setting = (key, value) => {
      if (isUnresolved(key) || runsProgram(key, value) || /^ext::/i.test(value ?? '')) program(key, value);
    };
    const pair = (a = '') => {
      const at = a.indexOf('=');
      setting(at < 0 ? a : a.slice(0, at), at < 0 ? '' : a.slice(at + 1));
    };
    const fromEnv = (a = '') => {
      const at = a.lastIndexOf('=');
      setting(a.slice(0, at), this.env[a.slice(at + 1)]);
    };

    for (const [name, value] of Object.entries(this.env)) {
      const key = /^GIT_CONFIG_KEY_(\d+)$/.exec(name);
      if (key) setting(value, this.env[`GIT_CONFIG_VALUE_${key[1]}`]);
      else if (/^GIT_CONFIG(_GLOBAL|_SYSTEM|_PARAMETERS)?$/.test(name)) {
        if (name === 'GIT_CONFIG_PARAMETERS') value.split("'").filter((v) => /\w=/.test(v)).forEach(pair);
        if (!/^(|\/dev\/null|nul)$/i.test(value)) this.ask(name, WHY.program);
      } else if (PROGRAM_ENV.test(name) && !HARMLESS_PROGRAM.test(value)) program(name, value);
    }

    const at = gitSubIndex(args);
    for (let i = 0; i < at; i++) {
      if (args[i] === '-c') pair(args[++i]);
      else if (args[i] === '--config-env') fromEnv(args[++i]);
      else if (args[i].startsWith('--config-env=')) fromEnv(args[i].slice(13));
      else if (args[i].startsWith('--exec-path=')) program('--exec-path');
    }

    const sub = args[at]?.toLowerCase();
    const end = args.indexOf('--', at + 1);
    const rest = args.slice(at + 1, end < 0 ? undefined : end);
    /** 값을 받는 옵션. re의 첫 번째 그룹은 붙여 쓴 값이다. */
    const option = (re, found) => rest.forEach((a, i) => {
      const m = re.exec(a);
      if (m) found(m[1] || rest[i + 1]);
    });
    if (/^(fetch|clone|ls-remote|fetch-pack|archive|remote|submodule)$/.test(sub)) {
      option(/^--(?:upl[a-z-]*|exec)(?:=([\s\S]*))?$/, (v) => program(`${sub} --upload-pack`, v));
      for (const a of args.slice(at + 1)) if (/^[\w-]+::/.test(a)) program(`${sub} ${a}`, /^ext::/i.test(a) ? a : '');
    }
    if (sub === 'clone') {
      option(/^-[a-z]*u([\s\S]*)$/, (v) => program('clone -u', v));
      option(/^(?:-c|--config(?:=|$))([\s\S]*)$/, pair);
    }
    if (/^(clone|init|init-db)$/.test(sub)) option(/^--templ[a-z]*(?:=([\s\S]*))?$/, () => program(`${sub} --template`));
    if (sub === 'grep') {
      rest.forEach((a, i) => {
        const m = /^(?:-[a-zA-Z0-9]*?O|--open[a-z-]*(?:=|$))([\s\S]*)$/.exec(a);
        // -e·-f 등의 값이면 검색어나 파일명이다.
        if (m && !/^-[^O-]*[efmABC]/.test(a) && !/^-[^-]*[efmABC]$/.test(rest[i - 1] ?? '')) program('grep -O', m[1]);
      });
    }
    if (sub === 'difftool') option(/^(?:-x|--extcmd(?:=|$))([\s\S]*)$/, (v) => program('difftool -x', v));
    if (sub === 'config') {
      const words = rest.filter((a) => !isOption(a));
      const key = words.findIndex((a) => runsProgram(a));
      if (key >= 0 && words[key + 1] && !HARMLESS_PROGRAM.test(words[key + 1])) program(`config ${words[key]}`, words[key + 1]);
    }
    if (sub === 'for-each-repo') {
      rest.forEach((a, i) => { if (!isOption(a) && gitVerdict(rest.slice(i))?.[0] === 'deny') this.deny(`git for-each-repo ${a}`, WHY.gitWrite); });
    }
  }

  wrapper(name, args, ctx) {
    const valued = WRAPPERS[name];
    let token = null;
    let i = 0;
    while (i < args.length) {
      const a = args[i];
      const variable = /^([A-Za-z_]\w*)=([\s\S]*)$/.exec(a);
      if (variable) this.env[variable[1]] = variable[2];
      const split = name === 'env' && /^(?:-[iv0]*S|--split-string(?:=|$))([\s\S]*)$/.exec(a);
      if (split) return this.text([split[1], ...args.slice(i + 1)].join(' '), 'bash', ctx.depth);
      if (name === 'wsl' && /^(-e|--exec|--)$/.test(a)) { i++; break; }
      const x = name === 'xargs' && xargsOption(a, args[i + 1]);
      if (x) {
        token = x.token ?? token;
        i += x.width;
      } else if (valued.includes(a) || (/^--\w\w[\w-]*$/.test(a) && valued.some((v) => v.startsWith(a)))) i += 2;
      else if (isOption(a) || a === '{}' || /^[A-Za-z_]\w*=/.test(a) || /^\d+(\.\d+)?[smhd]?$/.test(a)) i++;
      else break;
    }
    let rest = args.slice(i);
    if (name === 'xargs' || name === 'parallel') ctx = { ...ctx, appended: true };
    // parallel은 명령을 문자열 하나로도 받는다.
    if (name === 'parallel' && /\s/.test(rest[0] ?? '')) this.text(rest[0].replace(/\{[^{}\s]*\}/g, '$()'), 'bash', ctx.depth);
    // 표준 입력으로 바뀌는 자리는 미리 알 수 없는 값으로 다룬다.
    if (token) rest = rest.map((v) => v.split(token).join('$()'));
    if (name === 'watch') return this.text(rest.join(' '), 'bash', ctx.depth);
    if (name === 'flock') {
      const at = args.findIndex((a) => /^(-c|--command)$/.test(a));
      if (at >= 0) return this.text(args[at + 1] ?? '', 'bash', ctx.depth);
      rest = rest.slice(1);
    }
    if (!rest.length) {
      if (ctx.appended && name !== 'xargs') this.appendedScript(name, ctx);
      return;
    }
    // 값을 받는 옵션을 놓쳐 실행 대상을 잘못 짚더라도 뒤에 있는 git은 검사한다.
    const head = commandName(rest[0]);
    if (!NAME_ONLY.has(head) && !SEARCHERS.has(head)) {
      rest.forEach((v, j) => { if (j && commandName(v) === 'git') this.git(rest.slice(j + 1), { ...ctx, appended: false }); });
    }
    // 래퍼 뒤의 값은 PowerShell에서도 식이 아니라 실행 대상이다.
    this.command(rest, { ...ctx, seg: { ...ctx.seg, call: true } });
  }

  /** `xargs env`, `xargs bash -c`처럼 실행할 명령 전체가 표준 입력으로 정해지는 경우. */
  appendedScript(name, ctx) {
    this.stdinScript(ctx, 'bash');
    this.ask(`xargs ${name}`, WHY.opaque);
  }

  shell(args, ctx) {
    const at = args.findIndex((a) => /^-[a-z]*c$/.test(a));
    if (at >= 0 && args[at + 1] === undefined && ctx.appended) return this.appendedScript('셸 -c', ctx);
    if (at >= 0) return this.text(args[at + 1] ?? '', 'bash', ctx.depth);
    const file = args.find((a, i) => !isOption(a) && !/^\+\w+$/.test(a) && !STDIN_FILE.test(a)
      && !/^([-+]\w*[oO]|--rcfile|--init-file)$/.test(args[i - 1] ?? ''));
    if (file) return this.script(file, 'bash', ctx.depth);
    this.stdinScript(ctx, 'bash');
  }

  powershell(args, ctx) {
    // 바깥 셸이 확장한 변수로 시작하는 명령은 PowerShell이 그대로 실행한다.
    if (args.some((a) => /(^|[;|&{(\n])\s*[&.]?\s*["']?\$/.test(a) && ctx.seg.expands.has(a))) this.ask('PowerShell 명령', WHY.path);
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      if (/^[-/](e|ec|en[a-z]*)$/i.test(a)) return this.deny('PowerShell -EncodedCommand', WHY.opaque);
      if (/^[-/](c(o[a-z]*)?|f(i[a-z]*)?)$/i.test(a) && args[i + 1] === '-') return this.stdinScript(ctx, 'powershell');
      if (/^[-/]c(o[a-z]*)?$/i.test(a)) return this.text(args.slice(i + 1).join(' '), 'powershell', ctx.depth);
      if (/^[-/]f(i[a-z]*)?$/i.test(a)) return this.script(args[i + 1] ?? '', 'powershell', ctx.depth);
      if (/^[-/](ex[a-z]*|ep|v[a-z]*|w[a-z]*|inp[a-z]*|if|o[a-z]*|config[a-z]*)$/i.test(a)) { i++; continue; }
      if (!isOption(a)) return this.text(args.slice(i).join(' '), 'powershell', ctx.depth);
    }
    this.stdinScript(ctx, 'powershell');
  }

  /** 표준 입력으로 받는 스크립트: heredoc, here-string, 파이프. */
  stdinScript(ctx, dialect) {
    const { seg } = ctx;
    const hereString = seg.redirects.find((r) => r.op === '<<<');
    const file = seg.redirects.find((r) => r.op === '<');
    if (seg.heredocs.length) return seg.heredocs.forEach((h) => this.text(h, dialect, ctx.depth));
    if (hereString) return this.text(hereString.target, dialect, ctx.depth);
    if (file) return this.script(file.target, dialect, ctx.depth);
    if (seg.procsub) return this.ask('프로세스 치환으로 전달되는 스크립트', WHY.opaque);
    if (!seg.pipedFrom) return;
    const from = seg.pipedFrom;
    const source = from.words.map((x) => x.v);
    const known = /^(echo|printf|write-output)$/.test(commandName(source[0] ?? ''));
    if (known && !source.join(' ').includes('$')) return this.text(source.slice(1).filter((a) => !/^-[ne]+$/.test(a)).join(' '), dialect, ctx.depth);
    if (from.heredocs.length) return from.heredocs.forEach((h) => this.text(h, dialect, ctx.depth));
    this.ask('셸로 전달되는 파이프', WHY.opaque);
  }

  interpreter(language, args, ctx) {
    const { seg } = ctx;
    const { flag } = LANGUAGES[language];
    const at = args.findIndex((a, i) => !isOption(a) && (i === 0 || !isOption(args[i - 1])));
    const own = at < 0 ? args : args.slice(0, at);
    const codes = [];
    let module = null;
    if (language === 'other' && args[0] === 'eval') codes.push(args.slice(1).join(' '));
    for (let i = 0; i < own.length && module === null; i++) {
      const m = flag.exec(own[i]);
      const mod = language === 'python' && /^-[bBdEhiIOPqRsSuvVx]*m([\s\S]*)$/.exec(own[i]);
      if (mod) module = mod[1] || own[i + 1] || '';
      if (!m) continue;
      // `xargs python -c`처럼 코드가 표준 입력에서 오는 경우다.
      if (!m[1] && own[i + 1] === undefined) this.ask('인라인 코드', WHY.inline);
      codes.push(m[1] || own[++i] || '');
      if (language === 'python') break;
    }
    if (module !== null) {
      if (PYTHON_RUNNERS.test(module)) args.forEach((a) => this.inline('python', a, [], ctx));
      const file = module.replace(/\./g, '/');
      if (isDynamicPath(module)) this.ask(`python -m ${module}`, WHY.path);
      else if (!this.cwdUnknown) { // 저장소 안의 모듈일 때만 내용을 확인한다.
        this.script(`${file}.py`, 'code', ctx.depth);
        this.script(`${file}/__main__.py`, 'code', ctx.depth);
      }
    }
    for (const c of codes) this.inline(language, c, args, ctx);
    // perl -n/-p는 `명령 |` 모양의 인자를 파일 대신 실행한다.
    if (language === 'perl') {
      // `-pie 코드`의 e는 -i의 접미사지만 코드를 넘기려는 표기이므로 함께 검사한다.
      const typo = own.findIndex((a) => /^-\w*i\w*e$/.test(a));
      if (typo >= 0 && args[typo + 1]) this.inline('perl', args[typo + 1], args, ctx);
      for (const a of args) {
        if (/^\s*\||\|\s*$/.test(a) && !codes.includes(a)) {
          this.text(a.replace(/^\s*\||\|\s*$/g, ''), 'bash', ctx.depth + 1);
          this.ask('perl 인자의 파이프', WHY.inline);
        }
      }
    }
    // deno·bun은 `run` 뒤에 스크립트가 온다.
    const from = language === 'other' && args[0] === 'run' ? 1 : 0;
    const main = codes.length || module !== null ? -1
      : args.findIndex((a, i) => i >= from && !isOption(a) && !LANGUAGE_VALUED[language]?.test(args[i - 1] ?? ''));
    // 옵션 바로 뒤의 문서·데이터 파일은 옵션의 값일 수 있어 스크립트로 읽지 않는다.
    const data = (a, i) => i > 0 && isOption(args[i - 1]) && !isDynamicPath(a) && !this.cwdUnknown
      && /\.\w+$/.test(a) && !Object.hasOwn(SCRIPT_LANGUAGES, a.split('.').pop().toLowerCase());
    args.forEach((a, i) => {
      const preload = args[i - 1] === '-r' && language !== 'python';
      if ((i === main && !data(a, i)) || (preload && !codes.length)) this.script(a, 'code', ctx.depth);
      // 스크립트에 넘기는 인자는 경로가 정해져 있을 때만 확인한다.
      else if (/\.([cm]?js|ts|py|rb|pl|php)$/i.test(a) && !isDynamicPath(a) && !this.cwdUnknown) this.script(a, 'code', ctx.depth);
    });
    if (!codes.length) this.stdinCode(language, args, own, module, ctx);
  }

  /** 인터프리터가 표준 입력으로 받는 코드. 스크립트를 따로 지정했으면 표준 입력은 데이터다. */
  stdinCode(language, args, own, module, ctx) {
    const { seg } = ctx;
    const named = args.some((a, i) => !isOption(a) && !/^-[WXIrCKM]$/.test(args[i - 1] ?? ''));
    const reads = own.some((a) => STDIN_FILE.test(a)) || (module === null ? !named : /^(code|asyncio)$/.test(module));
    if (!reads) return seg.heredocs.forEach((h) => this.code(h, false, ctx.depth));
    if (seg.procsub) this.ask('프로세스 치환으로 전달되는 코드', WHY.inline);
    seg.heredocs.forEach((h) => this.inline(language, h, args, ctx));
    for (const r of seg.redirects) {
      if (r.op === '<<<') this.inline(language, r.target, args, ctx);
      else if (r.op === '<') this.script(r.target, 'code', ctx.depth, language);
    }
    const from = seg.pipedFrom;
    if (!from) return;
    const source = from.words.map((x) => x.v);
    const echo = /^(echo|printf|write-output)$/.test(commandName(source[0] ?? ''));
    if (from.heredocs.length) from.heredocs.forEach((h) => this.inline(language, h, args, { ...ctx, seg: from }));
    else if ((echo || from.words[0]?.quoted) && !from.expands.size) this.inline(language, source.slice(echo ? 1 : 0).join(' '), args, ctx);
    else this.ask('인터프리터로 전달되는 파이프', WHY.inline);
  }

  awk(args, ctx) {
    const codes = [];
    let given = false;
    for (let i = 0; i < args.length; i++) {
      const a = args[i];
      const file = /^(?:-[fE]|--file(?:=|$)|--exec(?:=|$))([\s\S]*)$/.exec(a);
      const source = /^(?:-e|--source(?:=|$))([\s\S]*)$/.exec(a);
      if (file || source) {
        const value = (file ?? source)[1] || args[++i] || '';
        given = true;
        if (source) codes.push(value);
        else if (STDIN_FILE.test(value)) this.ask('awk 표준 입력 코드', WHY.inline);
        else this.script(value, 'code', ctx.depth, 'awk');
      } else if (/^-[Fvil]$/.test(a)) i++;
      else if (a === '--' || !isOption(a)) {
        if (!given) codes.push(a === '--' ? args[i + 1] ?? '' : a);
        break;
      }
    }
    for (const c of codes) this.inline('awk', c, args, ctx);
  }

  /** GNU sed의 e 명령과 s///e는 외부 명령을 실행한다. */
  sed(args, ctx) {
    const codes = [];
    for (let i = 0; i < args.length; i++) {
      const m = /^(?:-[nErsuz]*e|--expression(?:=|$))([\s\S]*)$/.exec(args[i]);
      if (m) codes.push(m[1] || args[++i] || '');
    }
    if (!codes.length) codes.push(args.find((a) => !isOption(a)) ?? '');
    const address = String.raw`(?:\d+(?:~\d+)?|\$|/(?:\\.|[^/\\\n])*/[IM]*)`;
    const command = new RegExp(String.raw`(?:^|[;{}\n])\s*(?:${address}(?:\s*,\s*[~+]?${address})?)?\s*!?\s*e(?:[ \t]+([^\n]+)|\s*(?=[;}\n]|$))`, 'g');
    for (const c of codes) {
      for (const m of c.matchAll(command)) {
        if (m[1]) this.text(m[1], 'bash', ctx.depth + 1);
        this.ask('sed e 명령', WHY.inline);
      }
      if (/(?:^|[;{}\n\s\d$/!,])s([^\w\s\\])(?:\\.|(?!\1)[^\\])*\1(?:\\.|(?!\1)[^\\])*\1[gpiIM0-9]*e/.test(c)) {
        this.code(c, true, ctx.depth);
        this.ask('sed s///e', WHY.inline);
      }
    }
  }

  /** 인라인 코드 판정. 상수로 적힌 명령은 셸 명령과 같은 기준으로 보고, 남은 실행 표현은 사용자에게 묻는다. */
  inline(language, code, args, ctx) {
    const { drop = [], calls, runs, interpolates } = LANGUAGES[language];
    // 파이썬은 전각 문자 등으로 적은 식별자를 정규화해 실행한다.
    let rest = code.normalize('NFKC');
    this.code([rest, ...args].join('\n'), runs(rest) || runs(joinLiterals(rest)), ctx.depth);
    for (const re of drop) rest = rest.replace(re, ';');
    for (const re of calls) {
      rest = rest.replace(re, (whole, ...groups) => {
        const text = groups.slice(0, -2).find((g) => typeof g === 'string') ?? '';
        if (re.source.startsWith('`')) {
          if (/[$@#\\]/.test(text)) return whole;
          this.text(text, 'bash', ctx.depth + 1);
          return ' ';
        }
        const literals = text.match(new RegExp(LIT, 'g')) ?? [];
        if (literals.some((l) => /\\N\{/.test(l) || (interpolates && l[0] === '"' && /[$@]|#\{/.test(l)))) return whole;
        const words = literals.map((l) => decodeAnsiC(l.slice(1, -1)));
        if (words.length === 1) this.text(words[0], 'bash', ctx.depth + 1);
        else this.command(words, { seg: newSegment(null), dialect: 'bash', depth: ctx.depth + 1, env: {} });
        return ' ';
      });
    }
    const expanded = code !== '' && [...ctx.seg.expands].some((e) => e.endsWith(code));
    if (expanded || code.includes('$()') || runs(rest) || runs(joinLiterals(rest))) this.ask('인라인 코드', WHY.inline);
  }

  /** 인라인·표준 입력 코드는 승인을 받고, 스크립트 파일은 내용을 검사한다. */
  node(args, ctx) {
    const { seg } = ctx;
    // 옵션 바로 뒤의 인자는 옵션의 값일 수 있어 스크립트로 단정하지 않는다.
    const at = args.findIndex((a, i) => !isOption(a) && (i === 0 || !isOption(args[i - 1])));
    const own = at < 0 ? args : args.slice(0, at);
    const inline = own.some((a) => /^(-e|-p|-pe|--eval|--print)(=|$)/.test(a))
      || [...own, ctx.env.NODE_OPTIONS ?? ''].some((a) => /(^|[\s=])data:/i.test(a));
    if (inline) {
      own.forEach((a) => this.code(a, false, ctx.depth));
      this.ask('node 인라인 코드', '코드가 실행할 명령을 정적으로 모두 확인할 수 없습니다.');
    }
    const testing = own.includes('--test');
    const checking = own.some((a) => /^(--check|-c)$/.test(a)); // 문법만 확인하고 실행하지 않는다.
    let main = null;
    args.forEach((a, i) => {
      const preload = NODE_PRELOAD.test(args[i - 1] ?? '') ? a : /^(?:-r|--(?:require|import|loader|experimental-loader)=)([\s\S]+)$/.exec(a)?.[1];
      if (preload) return this.script(preload, 'code', ctx.depth);
      if (isOption(a) || NODE_VALUED.test(args[i - 1] ?? '')) return;
      // --test는 모든 인자를 실행하고, 그 밖에는 첫 스크립트 뒤의 인자가 데이터다.
      const runs = !checking && !inline && (testing || main === null);
      if (runs && !(testing && !isUnresolved(a) && isDynamicPath(a))) this.script(a, 'code', ctx.depth);
      else if ((/\.[cm]?[jt]s$/i.test(a) || (at < 0 || i <= at)) && !isDynamicPath(a) && !this.cwdUnknown) this.script(a, 'code', ctx.depth);
      if (runs && !isDynamicPath(a) && !this.cwdUnknown) this.script(`${a}.js`, 'code', ctx.depth);
      // 모르는 옵션의 값일 수도 있으므로 파일처럼 보일 때만 스크립트로 확정한다.
      if (i === at || /\.[cm]?[jt]s$/i.test(a)) main ??= a;
    });
    seg.heredocs.forEach((h) => this.code(h, false, ctx.depth));

    const input = seg.redirects.filter((r) => r.op.startsWith('<'));
    if (!seg.heredocs.length && !input.length && !seg.pipedFrom && !seg.procsub) return;
    const named = args.some((a, i) => !isOption(a) && !/^(-r|--require|--import|--loader|--experimental-loader)$/.test(args[i - 1] ?? ''));
    if (named && !args.some((a) => STDIN_FILE.test(a))) return;
    for (const r of input) {
      if (r.op === '<<<') this.code(r.target, false, ctx.depth);
      else this.script(r.target, 'code', ctx.depth);
    }
    if (seg.pipedFrom) this.code(seg.pipedFrom.words.map((x) => x.v).join(' '), false, ctx.depth);
    this.ask('node 표준 입력 코드', '코드가 실행할 명령을 정적으로 모두 확인할 수 없습니다.');
  }

  /** 다른 언어 코드에서 DB 드라이버, 비밀 파일, 외부 명령 실행을 찾는다. */
  code(code, executes = false, depth = 0) {
    if (/\b(pymysql|aiomysql|MySQLdb|mysql\.connector|jdbc:(mysql|mariadb))\b|['"](mysql2?|mariadb)(\/promise)?['"]\s*\)|from\s+['"](mysql2?|mariadb)/.test(code)) {
      this.deny('코드의 DB 드라이버 사용', WHY.db);
    }
    if (/(['"`/\\])(\.env(\.[\w.-]+)?|application-local\.\w+)['"`]/.test(code)) this.deny('코드의 비밀 파일 접근', WHY.secret);
    const runs = executes || /child_process|\bexec(File)?(Sync)?\s*\(|\bspawn(Sync)?\s*\(|subprocess|os\.(system|popen|exec)|\bsystem\s*\(|\bpopen\b/i.test(code);
    if (!runs) return;
    for (const c of new Set([code, joinLiterals(code)])) {
      if (/\b(mysql(dump|admin|sh|import|check|pump)?|mariadb(-dump)?)(\.exe)?\b/i.test(c)) this.deny('코드의 DB 클라이언트 실행', WHY.db);
      if (/\bgit(\.exe)?\b['"`,\s\]\[-]+([^;\n]{0,80}['"`,\s])?(commit|push|reset|restore|clean|checkout|stash|rebase)\b/i.test(c)) {
        this.deny('코드의 Git 명령 실행', WHY.gitWrite);
      }
      this.gitInCode(c, depth);
    }
  }

  /** 외부 명령을 실행하는 코드에 문자열이나 인자 배열로 적힌 Git 명령을 셸 명령과 같은 기준으로 판정한다. */
  gitInCode(code, depth) {
    for (const m of code.matchAll(/(['"])((?:\\[\s\S]|(?!\1)[^\\\n])*)\1|`((?:\\[\s\S]|[^\\`])*)`/g)) {
      let command = decodeAnsiC(m[2] ?? m[3]);
      if (!/\bgit(\.exe)?(\s|$)/i.test(command) || !/\s/.test(command)) continue;
      // 뒤에 값을 이어 붙이면 인자를 알 수 없다.
      if (/^\s*(\+|%|\.\s*(concat|format|join|replace))/.test(code.slice(m.index + m[0].length, m.index + m[0].length + 40))) command += '$()';
      if (parse(command, 'bash')) this.text(command, 'bash', depth + 1);
    }
    for (const m of code.matchAll(/(['"`])(?:[^'"`\n]*[\\/])?git(?:\.exe)?\1\s*,\s*\[?([^\])]*)/gi)) {
      const words = m[2].split(',').map((s) => s.trim()).filter(Boolean)
        .map((s) => /^(['"`])([^'"`]*)\1$/.exec(s)?.[2] ?? '$');
      // 목록이 식으로 끝나면 뒤에 다른 인자가 더 있을 수 있다.
      if (words.at(-1) === '$') words.push('$');
      this.git(words, { depth: depth + 1 });
    }
  }

  script(file, dialect, depth, language = SCRIPT_LANGUAGES[file.split('.').pop().toLowerCase()]) {
    const base = commandName(file.replace(/\\/g, '/'));
    if (!base || base === 'gradlew') return;
    if (base === 'replica.ps1') return this.deny(base, `원본 DEV DB를 조회·덤프하는 스크립트입니다. ${WHY.db}`);
    if (base === 'run.ps1' || base === 'dev.ps1') return this.ask(base, '격리 DEV·통합 검증 스크립트는 사용자 승인 후 실행합니다.');
    const target = expandHome(file);
    if (isDynamicPath(file) || (this.cwdUnknown && !path.isAbsolute(toNative(target)))) return this.ask(`스크립트 ${file}`, WHY.path);
    const abs = resolvePath(target, this.cwd);
    if (isInside(abs, path.join(projectDir, '.claude', 'hooks')) || this.scanned.has(abs)) return;
    this.scanned.add(abs);
    let content;
    try {
      const stat = fs.statSync(abs);
      if (!stat.isFile()) return;
      if (stat.size > MAX_SCRIPT_BYTES) return this.ask(base, '스크립트가 커서 내용을 검사하지 않았습니다.');
      content = fs.readFileSync(abs, 'utf8').replace(/^\uFEFF/, '');
    } catch { return; }
    // 백틱처럼 언어마다 다른 실행 표현은 해당 언어의 규칙으로 찾는다.
    if (dialect === 'code') this.code(content, !!LANGUAGES[language]?.runs(content), depth);
    else this.text(content, dialect, depth + 1);
  }

  remove(name, args) {
    const recursive = args.some((a) => /^-(\w*[rR]\w*|-recursive|recurse)$/.test(a) || /^\/s$/i.test(a)) || name === 'find -delete';
    for (const t of positional(args.filter((a) => !/^\/[sqfp]$/i.test(a)))) {
      if (/^("?\$(\{?(TMPDIR|TEMP|TMP)\}?|env:(TEMP|TMP)))[/\\]./i.test(t)) continue;
      if (t.includes('$')) { this.ask(`${name} ${t}`, '삭제 대상을 미리 확인할 수 없습니다.'); continue; }
      const fixed = t.replace(/[*?[].*$/, '');
      const where = locate(fixed === '' ? '.' : fixed, this.cwd);
      if (where === 'scratch') continue;
      if (where === 'git') this.deny(`${name} ${t}`, WHY.gitDiscard);
      else if (where === 'root' && (recursive || fixed !== t)) this.deny(`${name} ${t}`, '프로젝트 주요 폴더의 일괄 삭제는 금지되어 있습니다.');
      else if (where === 'tripbora') this.deny(`${name} ${t}`, '이 작업 트리 밖의 TripBora 코드·데이터는 삭제하지 않습니다.');
      else this.ask(`${name} ${t}`, '커밋되지 않은 변경이 함께 사라질 수 있습니다.');
    }
  }

  copy(name, args) {
    const list = positional(args);
    if (list.length < 2) return;
    const target = list.at(-1);
    if (target.includes('$')) return;
    let isDir = false;
    try { isDir = fs.statSync(resolvePath(target, this.cwd)).isDirectory(); } catch { /* 새 파일 */ }
    for (const source of list.slice(0, -1)) {
      this.overwrite(isDir ? path.join(target, path.basename(source)) : target);
      if (/^(mv|mi|move|move-item)$/.test(name) && !source.includes('$') && locate(source, this.cwd) !== 'scratch') {
        this.ask(`${name} ${source}`, '원본 위치의 파일이 이동합니다.');
      }
    }
  }

  gradle(args) {
    for (const a of args) {
      if (isOption(a)) continue;
      const task = a.split(':').pop();
      if (/^(backfill|flyway)/i.test(task) || BACKFILL_TASKS.some((t) => abbreviates(task, t))) this.deny(`gradle ${task}`, `DB 데이터를 변경하는 작업입니다. ${WHY.db}`);
      else if (abbreviates(task, 'bootRun') || abbreviates(task, 'bootTestRun')) this.ask(`gradle ${task}`, '앱 기동은 DB에 연결하고 Flyway를 적용합니다.');
    }
  }

  github(args) {
    const [group, action] = args.filter((a) => !isOption(a));
    if (/^(pr merge|repo (sync|delete|archive))$/.test(`${group} ${action}`)) return this.deny(`gh ${group} ${action}`, WHY.gitWrite);
    if (group === 'api') {
      if (args.some((a) => /^(-X|--method|-f|-F|--field|--raw-field|--input)/.test(a))) this.ask('gh api', 'GitHub 데이터를 변경할 수 있습니다.');
      return;
    }
    if (!group || /^(search|status|help|version)$/.test(group) || /^(view|list|status|diff|checks|watch|download)$/.test(action ?? '')) return;
    this.ask(`gh ${group} ${action ?? ''}`.trim(), 'GitHub에 영향을 줄 수 있습니다.');
  }

  http(name, args) {
    for (const a of args) {
      if (/^(https?:\/\/)?([\w-]+\.)*tripbora\.com([/:?]|$)/i.test(a)) return this.deny(`${name} ${a}`, WHY.prod);
    }
    const method = args.find((a, i) => /^(-X|--request|-method)$/i.test(args[i - 1] ?? '')) ?? args.map((a) => /^-X(\w+)$/.exec(a)?.[1]).find(Boolean);
    const body = args.some((a) => /^(-d|-F|-T|--data.*|--form.*|--upload-file|--json|--post-.*|--body-.*|-body|-infile|-form)(=|$)/i.test(a) && a !== '-f');
    if ((method && !/^(get|head|options)$/i.test(method)) || body) this.ask(`${name} 쓰기 요청`, '외부 서비스나 DEV 데이터를 변경할 수 있습니다.');
  }

  docker(args, ctx) {
    const everything = [...args, ...Object.entries(ctx.env).filter(([k]) => /^(COMPOSE|DOCKER)_/.test(k)).map(([, v]) => v)];
    const prod = everything.some((a) => /tripbora[-_]prod|compose\.prod|docker-prod\.env/i.test(a));
    const { sub, rest, options } = dockerSplit(args, ['--context', '-c', '--host', '-H', '--config', '-l', '--log-level']);
    if (sub === undefined) return;

    if (sub === 'compose') {
      const c = dockerSplit(rest, ['-f', '--file', '-p', '--project-name', '--env-file', '--profile', '--project-directory', '--parallel', '--ansi']);
      if (/^(ps|logs|ls|images|version|top|port|events)$/.test(c.sub ?? '') || !c.sub) return;
      if (prod) return this.deny(`docker compose ${c.sub}`, WHY.prod);
      if (c.sub === 'config' && c.rest.some((a) => /^(-q|--quiet|--services|--volumes|--images|--profiles)$/.test(a))) return;
      if (c.sub === 'config') return this.deny('docker compose config', `환경변수의 비밀값이 출력됩니다. --quiet를 사용하세요. ${WHY.secret}`);
      if (/^(down|rm)$/.test(c.sub) && c.rest.some((a) => /^(-v|--volumes|-\w*v\w*)$/.test(a))) return this.deny(`docker compose ${c.sub} -v`, WHY.data);
      if (c.sub === 'exec' || c.sub === 'run') return this.container(`compose ${c.sub}`, c.rest, ctx);
      return this.ask(`docker compose ${c.sub}`, 'Compose 실행은 사용자 승인 후 진행합니다.');
    }
    const [action] = rest.filter((a) => !isOption(a));
    if (/^(ps|images|logs|version|info|stats|top|port|search|history|diff|events)$/.test(sub)) return;
    if (/^(image|network|volume|context|container|system|builder|buildx)$/.test(sub) && /^(ls|list|inspect|show|df|history|ps|logs|version|top)$/.test(action ?? '') && !(sub === 'container' && action === 'inspect')) return;
    if (prod) return this.deny(`docker ${sub}`, WHY.prod);
    if (sub === 'exec' || sub === 'run' || sub === 'create' || (sub === 'container' && /^(exec|run|create)$/.test(action ?? ''))) {
      return this.container(sub === 'container' ? action : sub, sub === 'container' ? rest.slice(rest.indexOf(action) + 1) : rest, ctx);
    }
    if (/^(prune|rm|remove)$/.test(action ?? '') && /^(volume|system)$/.test(sub)) return this.deny(`docker ${sub} ${action}`, WHY.data);
    if (sub === 'rm' && rest.some((a) => /^(-v|--volumes|-\w*v\w*)$/.test(a))) return this.deny('docker rm -v', WHY.data);
    if (options.some((o) => /^(-H|--host)/.test(o))) return this.ask('docker --host', '원격 Docker 엔진을 사용합니다.');
    this.ask(`docker ${sub}`, '컨테이너 상태를 바꾸거나 환경변수를 노출할 수 있습니다.');
  }

  /** 컨테이너 안에서 실행하는 명령. DB 컨테이너는 어떤 명령이든 차단한다. */
  container(label, rest, ctx) {
    const valued = /^(-e|--env|-u|--user|-w|--workdir|--env-file|--name|--network|--network-alias|-v|--volume|--mount|-p|--publish|-l|--label|--entrypoint|--tmpfs|--index|--detach-keys|--platform|--pull)$/;
    let i = 0;
    let entry = null;
    while (i < rest.length && isOption(rest[i])) {
      if (rest[i] === '--entrypoint') entry = rest[i + 1];
      const eq = /^--entrypoint=(.+)$/.exec(rest[i]);
      if (eq) entry = eq[1];
      i += valued.test(rest[i]) ? 2 : 1;
    }
    const target = rest[i] ?? '';
    const inside = [...(entry ? [entry] : []), ...rest.slice(i + 1)];
    if (label.endsWith('exec') && /(mysql|mariadb|(^|[-_])db([-_]|$))/i.test(target)) return this.deny(`docker ${label} ${target}`, WHY.db);
    if (inside.length) this.command(inside, ctx);
    this.ask(`docker ${label} ${target}`, '컨테이너 안에서 명령을 실행합니다.');
  }
}

const BACKFILL_TASKS = ['backfillDestinationCommentLanguages', 'backfillPostCommentLanguages', 'backfillCourseCommentLanguages',
  'backfillUserPostLanguages', 'backfillCourseLanguages', 'backfillSharedTranslationCache'];

/** Gradle은 bR처럼 줄인 작업 이름을 받는다. 단어가 둘 이상인 축약만 비교한다. */
function abbreviates(token, task) {
  if (token.toLowerCase() === task.toLowerCase()) return true;
  const humps = (s) => s.match(/^[a-z]+|[A-Z][a-z]*/g) ?? [];
  const a = humps(token);
  const b = humps(task);
  return a.length >= 2 && a.join('') === token && a.length <= b.length && a.every((h, i) => b[i].startsWith(h));
}

function positional(args) {
  const out = [];
  for (let i = 0; i < args.length; i++) {
    if (PS_VALUE_PARAMS.test(args[i])) { i++; continue; }
    if (args[i] === '--' || isOption(args[i])) continue;
    out.push(...(args[i].includes(',') && !/[\\/]/.test(args[i].split(',')[0]) ? args[i].split(',') : [args[i]]));
  }
  return out.filter(Boolean);
}

function dockerSplit(args, valued) {
  const options = [];
  let i = 0;
  while (i < args.length && isOption(args[i])) {
    options.push(args[i]);
    i += valued.includes(args[i]) ? 2 : 1;
  }
  return { sub: args[i], rest: args.slice(i + 1), options };
}

/** git branch·tag의 조회 옵션. list가 있으면 이름 인자는 만들 이름이 아니라 검색 패턴이다. */
const REF_LIST = /^--(list|contains|no-contains|merged|no-merged|points-at)(=[\s\S]*)?$/;
const REF_DISPLAY = /^--(sort|format|color|no-color|column|no-column|ignore-case|omit-empty)(=[\s\S]*)?$/;
const REF_QUERY = {
  branch: { list: /^-[arivq]*l[arlivq]*$/, display: /^(-[arivq]+|--(all|remotes|show-current|verbose|quiet|no-abbrev|abbrev(=\d+)?))$/ },
  tag: { list: /^(-i*[lv][liv]*(n\d*)?|-i*n\d*|--verify)$/, display: /^-i+$/ },
};

/** 조회로 확인된 형태만 true. 모르는 옵션, 줄인 옵션, 실행할 때 정해지는 인자는 변경으로 본다. */
function isRefQuery(sub, rest, appended) {
  if (appended || rest.some(isUnresolved)) return false;
  let lists = false;
  let names = false;
  for (let i = 0; i < rest.length; i++) {
    const a = rest[i];
    if (a === '--') { names ||= i < rest.length - 1; break; }
    if (!isOption(a)) names = true;
    else if (REF_LIST.test(a) || REF_QUERY[sub].list.test(a)) lists = true;
    else if (/^--(sort|format)$/.test(a)) i++; // 다음 인자는 옵션처럼 보여도 값이다.
    else if (!REF_DISPLAY.test(a) && !REF_QUERY[sub].display.test(a)) return false;
  }
  return lists || !names;
}

/** refspec의 대상이 refs/heads·refs/tags인지. 대상이 없거나 refs/remotes 등이면 false. */
function writesLocalRef(spec) {
  const at = spec.lastIndexOf(':');
  const to = at < 0 ? '' : spec.slice(at + 1);
  return to !== '' && !/^(refs\/(?!(heads|tags)\/)[^*/]+\/|remotes\/)/i.test(to);
}

/** git fetch가 로컬 브랜치·태그를 직접 만들거나 갱신·삭제하는지. globals는 fetch 앞의 전역 옵션이다. */
function fetchesLocalRefs(globals, rest, appended) {
  if (appended || rest.some(isUnresolved)) return true;
  if (globals.some((a) => /remote\..*\.(fetch|tagopt|mirror)=/i.test(a))) return true;
  const words = [];
  for (let i = 0; i < rest.length; i++) {
    const a = rest[i];
    if (a === '--') { words.push(...rest.slice(i + 1)); break; }
    if (!isOption(a)) words.push(a);
    else if (/^(--(ta(gs?)?|prune-.*|st.*)|-[a-zA-Z46]*[tP][a-zA-Z46]*)$/.test(a)) return true;
    else if (/^--refm/.test(a)) {
      if (writesLocalRef(a.includes('=') ? a.slice(a.indexOf('=') + 1) : rest[++i] ?? '')) return true;
    } else if (/^(--(upload-pack|jobs|depth|deepen|shallow-since|shallow-exclude|server-option|negotiation-\w+|filter)|-[a-zA-Z46]*[jo])$/.test(a)) i++;
  }
  // 첫 단어는 원격 이름이나 URL이다. `tag <이름>`은 refs/tags/<이름>:refs/tags/<이름>과 같다.
  return words.slice(1).some((w) => w === 'tag' || writesLocalRef(w));
}

/** 값이 외부 프로그램이나 셸 명령인 Git 설정. */
const PROGRAM_CONFIG = new RegExp(`^(${[
  'core\\.(pager|editor|sshcommand|askpass|fsmonitor|gitproxy|alternaterefscommand)', 'pager\\..+', 'sequence\\.editor',
  'diff\\.external', 'diff\\..+\\.(command|textconv)', '(difftool|mergetool|guitool|browser|man)\\..+\\.(cmd|path)', 'merge\\..+\\.driver',
  'filter\\..+\\.(clean|smudge|process)', 'credential\\.(.+\\.)?helper', 'gpg\\.(.+\\.)?program', 'gpg\\.ssh\\.defaultkeycommand',
  'interactive\\.difffilter', 'trailer\\..+\\.(command|cmd)', 'web\\.browser', 'uploadpack\\.packobjectshook',
  'remote\\..+\\.(uploadpack|receivepack)', 'submodule\\..+\\.update', 'tar\\..+\\.command', 'hook\\..+\\.command',
  'sendemail\\..*(cmd|smtpserver)', 'imap\\.tunnel', 'instaweb\\.(httpd|browser)', 'lfs\\.(.+\\.)?(customtransfer|extension)\\..+',
].join('|')})$`);
/** 다른 설정·Hook·원격 도우미를 끌어오는 Git 설정. */
const INCLUDE_CONFIG = /^(include\.path|includeif\..+\.path|init\.templatedir|core\.hookspath|url\.ext::.*|protocol\.(.+\.)?allow|remote\..+\.vcs)$/;
const PROGRAM_ENV = /^(GIT_PAGER|PAGER|GIT_EDITOR|EDITOR|VISUAL|GIT_SEQUENCE_EDITOR|GIT_SSH|GIT_SSH_COMMAND|GIT_ASKPASS|SSH_ASKPASS|GIT_EXTERNAL_DIFF|GIT_PROXY_COMMAND|GIT_EXEC_PATH|GIT_TEMPLATE_DIR)$/;
const HARMLESS_PROGRAM = /^(|true|false|:|\d+|cat|more|less(\s+-\w+)*)$/i;

/** 이 설정으로 Git이 외부 프로그램을 실행할 수 있는지. value가 undefined면 값을 모르는 경우다. */
function runsProgram(key, value) {
  const k = key.toLowerCase();
  if (INCLUDE_CONFIG.test(k)) return !/^(|\/dev\/null|nul|never)$/i.test(value ?? '?');
  return PROGRAM_CONFIG.test(k) && !HARMLESS_PROGRAM.test(value ?? '?');
}

/** 기존대로 통과시키는 조회·저수준 명령. 여기와 gitVerdict에 없는 이름은 별칭이나 외부 명령일 수 있다. */
const GIT_READ = new Set(`annotate archive backfill blame bugreport bundle cat-file check-attr check-ignore check-mailmap check-ref-format cherry
  clone column commit-graph count-objects describe diagnose diff diff-files diff-index diff-pairs diff-tree fast-export fetch-pack fmt-merge-msg
  for-each-ref format-patch format-rev fsck fsck-objects get-tar-commit-id grep hash-object help index-pack init init-db interpret-trailers
  last-modified log ls-files ls-remote ls-tree mailinfo mailsplit merge-base merge-file merge-tree mktag mktree multi-pack-index name-rev
  pack-objects pack-redundant pack-refs patch-id pickaxe prune-packed range-diff repack repo request-pull rerere rev-list rev-parse shortlog show
  show-branch show-index show-ref status stripspace survey unpack-file unpack-objects update-server-info url-parse var verify-commit verify-pack
  verify-tag version whatchanged write-tree`.split(/\s+/));
/** gitVerdict가 따로 판정하는 내장 명령. 별칭으로 바꿀 수 없어 도움말 형태를 믿을 수 있다. */
const GIT_JUDGED = new Set(`add am apply bisect branch checkout checkout-index cherry-pick citool clean commit commit-tree config difftool fast-import
  fetch filter-branch gc history http-push maintenance merge mergetool mv notes prune pull push quiltimport read-tree rebase reflog refs remote replace
  replay reset restore revert rm send-pack sparse-checkout stage stash submodule subtree switch symbolic-ref tag update-index update-ref
  worktree`.split(/\s+/));

/** 전역 옵션을 건너뛴 하위 명령의 위치. */
function gitSubIndex(args) {
  let i = 0;
  while (i < args.length && isOption(args[i])) {
    i += /^(-C|-c|--git-dir|--work-tree|--namespace|--exec-path|--config-env|--super-prefix|--attr-source)$/.test(args[i]) ? 2 : 1;
  }
  return i;
}

/**
 * Git 하위 명령 판정. [단계, 이름, 사유] 또는 통과 시 null.
 * appended는 xargs처럼 실행할 때 인자가 더 붙는 경우다.
 */
function gitVerdict(args, appended = false) {
  // `-h`는 메시지나 파일명일 수도 있으므로 `git <하위 명령> -h|--help` 형태만 도움말로 본다.
  if (!appended && args.length === 2 && /^(-h|--help)$/.test(args[1])
    && (GIT_READ.has(args[0].toLowerCase()) || GIT_JUDGED.has(args[0].toLowerCase()))) return null;
  const i = gitSubIndex(args);
  if (args.slice(0, i).some((a, j) => /^(-c|--config-env=)alias\./i.test(a) || (/^alias\./i.test(a) && /^(-c|--config-env)$/.test(args[j - 1])))) {
    return ['deny', '-c alias', WHY.gitWrite];
  }
  const sub = args[i]?.toLowerCase();
  if (!sub) return appended ? ['deny', '(하위 명령 없음)', `하위 명령이 표준 입력으로 정해집니다. ${WHY.opaque}`] : null;
  const rest = args.slice(i + 1);
  const has = (re) => rest.some((a) => re.test(a));
  const words = rest.filter((a) => !isOption(a));
  const deny = (label, why) => ['deny', label, why];

  if (!/^[a-z][a-z0-9-]*$/.test(sub)) {
    const guarded = appended || /^\{.*\b(commit|push|reset|restore|clean|checkout)\b/.test(sub);
    return [guarded ? 'deny' : 'ask', sub, '하위 명령이 실행할 때 정해져 미리 확인할 수 없습니다.'];
  }
  if (/^(commit|push|merge|rebase|cherry-pick|revert|am|pull|commit-tree|update-ref|filter-branch|filter-repo|fast-import|replace|send-pack|http-push|notes)$/.test(sub)) {
    return sub === 'notes' && /^(list|show)?$/.test(words[0] ?? '') ? null : deny(sub, WHY.gitWrite);
  }
  if (/^(reset|restore|clean|checkout|checkout-index|read-tree|bisect|prune)$/.test(sub)) return deny(sub, WHY.gitDiscard);
  switch (sub) {
    case 'stash': return /^(list|show)$/.test(words[0] ?? '') ? null : deny(sub, WHY.gitDiscard);
    case 'switch': return has(/^(-f|--force|--discard-changes|-C|--force-create)$/) ? deny(sub, WHY.gitDiscard) : ['ask', sub, '작업 브랜치를 바꿉니다.'];
    case 'rm': return has(/^(--cached|-n|--dry-run)$/) ? ['ask', sub, '스테이징 상태를 바꿉니다.'] : deny(sub, WHY.gitDiscard);
    case 'fetch': return fetchesLocalRefs(args.slice(0, i), rest, appended) ? ['ask', sub, '로컬 브랜치나 태그를 직접 만들거나 갱신·삭제할 수 있습니다.'] : null;
    case 'branch': return isRefQuery(sub, rest, appended) ? null : ['ask', sub, '브랜치를 만들거나 변경·삭제합니다.'];
    case 'tag': return isRefQuery(sub, rest, appended) ? null : ['ask', sub, '태그를 만들거나 변경·삭제합니다.'];
    case 'worktree': return /^(remove|prune)$/.test(words[0] ?? '') ? deny(`${sub} ${words[0]}`, WHY.gitDiscard) : words[0] === 'list' ? null : ['ask', sub, '작업 트리를 변경합니다.'];
    case 'reflog': return /^(expire|delete)$/.test(words[0] ?? '') ? deny(`${sub} ${words[0]}`, WHY.gitWrite) : null;
    case 'apply':
      if (has(/^(-R|--reverse)$/)) return deny('apply -R', WHY.gitDiscard);
      return has(/^(--check|--stat|--numstat|--summary)$/) ? null : ['ask', sub, '작업 트리 파일을 변경합니다.'];
    case 'symbolic-ref': return words.length > 1 || has(/^(-d|--delete)$/) ? deny(sub, WHY.gitWrite) : null;
    case 'config':
      if (words.some((a) => /^alias\./i.test(a)) && !has(/^(--get.*|--list|-l)$/)) return deny('config alias', WHY.gitWrite);
      if (has(/^(--get.*|--list|-l|--show-origin)$/) || (/^(get|list)$/.test(words[0] ?? '')) || (words.length === 1 && !has(/^--(unset|remove|rename|add|replace).*/))) return null;
      return words.length ? ['ask', sub, 'Git 설정을 변경합니다.'] : null;
    case 'add': case 'stage': case 'mv': case 'gc': case 'update-index': case 'sparse-checkout': case 'difftool': case 'mergetool':
      return ['ask', sub, 'Git 상태나 작업 트리를 변경합니다.'];
    case 'remote': return /^(add|set-url|remove|rm|rename|prune)$/.test(words[0] ?? '') ? ['ask', `${sub} ${words[0]}`, '원격 설정을 변경합니다.'] : null;
    case 'submodule': return /^(status|summary)?$/.test(words[0] ?? '') ? null : ['ask', sub, '하위 모듈을 변경합니다.'];
    // 커밋을 만들거나 원격에 올리는 하위 명령
    case 'history': case 'citool': case 'quiltimport': return deny(sub, WHY.gitWrite);
    case 'subtree':
      return /^(add|merge|pull|push)$/.test(words.find((a) => /^(add|merge|pull|push|split)$/.test(a)) ?? '')
        ? deny(sub, WHY.gitWrite) : ['ask', sub, '브랜치를 만들거나 변경할 수 있습니다.'];
    case 'svn': case 'p4':
      return has(/^(dcommit|commit-diff|set-tree|submit)$/) ? deny(sub, WHY.gitWrite) : ['ask', sub, '브랜치나 작업 트리를 변경할 수 있습니다.'];
    case 'lfs':
      if (words[0] === 'push') return deny('lfs push', WHY.gitWrite);
      return /^(env|fsck|logs|ls-files|status|version)?$/.test(words[0] ?? '') ? null : ['ask', sub, 'LFS 저장소나 작업 트리를 변경할 수 있습니다.'];
    case 'refs': return /^(list|verify|exists)$/.test(words[0] ?? '') ? null : ['ask', sub, '브랜치와 태그 저장소를 변경합니다.'];
    default:
      return GIT_READ.has(sub) ? null : ['ask', sub, '별칭이나 외부 명령이거나, 브랜치·태그를 바꿀 수 있는 하위 명령입니다.'];
  }
}

/* ---------- 도구별 입력 ---------- */

function* fields(value) {
  if (!value || typeof value !== 'object') return;
  for (const [k, v] of Object.entries(value)) {
    if (typeof v === 'string') yield [k, v];
    else yield* fields(v);
  }
}

function inspect(input) {
  if (!input || typeof input !== 'object' || Array.isArray(input) || typeof input.tool_name !== 'string' || !input.tool_name) {
    throw new Error('tool_name이 없습니다.');
  }
  const tool = input.tool_name;
  const data = input.tool_input;
  if (!data || typeof data !== 'object') throw new Error('tool_input이 없습니다.');
  const guard = new Guard(typeof input.cwd === 'string' && input.cwd ? path.resolve(toNative(input.cwd)) : projectDir);

  if (tool === 'Bash' || tool === 'PowerShell' || tool === 'Monitor') {
    if (tool === 'Monitor' && data.command === undefined && data.ws) return guard;
    if (typeof data.command !== 'string') throw new Error('command가 문자열이 아닙니다.');
    guard.text(data.command, tool === 'PowerShell' ? 'powershell' : 'bash');
    return guard;
  }
  if (tool.startsWith('mcp__')) {
    const [, server, ...rest] = tool.split('__');
    const action = rest.join('__');
    if (/^(idea|jetbrains|intellij|datagrip)/i.test(server) && /sql|database|schema|query|table_data/i.test(action)) guard.deny(tool, WHY.db);
    if (/mysql|mariadb/i.test(tool)) guard.deny(tool, WHY.db);
    if (/run_configuration/i.test(action)) guard.ask(tool, 'IDE 실행 구성은 앱이나 DB 작업을 시작할 수 있습니다.');
    for (const [key, value] of fields(data)) {
      if (/^(command|cmd|shellCommand|commandLine)$/i.test(key)) {
        guard.text(value, 'bash');
        guard.text(value, 'powershell');
      } else if (/^(path|paths|file|file_?path|pathInProject|filename|uri)$/i.test(key) && isSecretPath(value)) guard.deny(value, WHY.secret);
    }
    return guard;
  }
  for (const key of ['file_path', 'path', 'notebook_path', 'glob']) {
    if (typeof data[key] === 'string' && !data[key].startsWith('!') && isSecretPath(data[key])) guard.deny(data[key], WHY.secret);
  }
  return guard;
}

function block(message) {
  fs.writeSync(2, `[TripBora 안전장치] ${message}\n`);
  process.exit(2);
}

process.on('uncaughtException', (e) => block(`검사 중 오류가 발생해 차단했습니다. (${e.message})`));

try {
  const input = JSON.parse(fs.readFileSync(0, 'utf8').replace(/^\uFEFF/, ''));
  const result = inspect(input);
  if (result.level === 'deny') block(result.reason);
  if (result.level === 'ask') {
    fs.writeSync(1, JSON.stringify({
      hookSpecificOutput: {
        hookEventName: 'PreToolUse',
        permissionDecision: 'ask',
        permissionDecisionReason: `[TripBora 안전장치] ${result.reason}`,
      },
    }));
  }
} catch (e) {
  block(`입력을 확인할 수 없어 차단했습니다. (${e.message})`);
}
