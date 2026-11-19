import path from 'node:path';

// Bounded shell grammar. Unsupported or malformed syntax returns null. Shell
// substitutions are inspected; interpreter source in heredocs remains opaque.
export function parseShell(command, depth = 0) {
  if (typeof command !== 'string' || !command.trim() || command.length > 131072 || depth > 16) return null;
  const commands = [], nested = [], docs = [];
  let words = [], redirects = [], word = '', started = false, quote = '', i = 0, pending = null;
  const loops = [];
  let expecting = false, quoted = false;
  function flushWord() {
    if (!started) return;
    if (pending) {
      if (pending.startsWith('<<')) docs.push({ delimiter: word, tabs: pending === '<<-', expand: !quoted, shell: /^(?:ba|da|z|k)?sh$/.test(path.posix.basename(words[0] || '')) });
      else if (pending.includes('>') && !/^&(?:\d+|-)$/.test(word)) redirects.push(word);
      pending = null;
    } else words.push(word);
    word = ''; started = false; quoted = false;
  }
  function flushCommand() {
    flushWord();
    if (pending) throw Error('missing redirect target');
    if (words[0] === 'for') {
      if (!/^[A-Za-z_]\w*$/.test(words[1] || '') || words[2] !== 'in') throw Error('unsupported loop');
      loops.push(false); words = [];
    } else {
      if (words[0] === 'do') { if (!loops.length || loops.at(-1)) throw Error('unexpected do'); loops[loops.length - 1] = true; words.shift(); }
      if (words[0] === 'done') { if (!loops.at(-1) || words.length !== 1) throw Error('unexpected done'); loops.pop(); words = []; }
      if (words.length || redirects.length) commands.push({ words, redirects });
      words = [];
    }
    redirects = [];
  }
  try {
    while (i < command.length) {
      const c = command[i], next = command[i + 1];
      if (c === '\\' && quote !== "'") {
        if (++i >= command.length) return null;
        if (command[i] !== '\n') { word += command[i]; started = true; }
        i++; continue;
      }
      if ((c === '$' && next === '(' || c === '`') && quote !== "'") {
        const backtick = c === '`';
        let j = i + (backtick ? 1 : 2), level = 1, q = '';
        const begin = j;
        for (; j < command.length; j++) {
          const ch = command[j];
          if (ch === '\\' && q !== "'") { j++; continue; }
          if (q) { if (ch === q) q = ''; continue; }
          if (ch === "'" || ch === '"') { q = ch; continue; }
          if (backtick && ch === '`' || !backtick && ch === ')' && --level === 0) break;
          if (!backtick && ch === '(') level++;
        }
        if (j >= command.length) return null;
        const sub = parseShell(command.slice(begin, j), depth + 1);
        if (!sub) return null;
        nested.push(...sub); word += '$dynamic'; started = true; i = j + 1; continue;
      }
      if (quote) { if (c === quote) quote = ''; else word += c; i++; continue; }
      if (c === "'" || c === '"') { quote = c; quoted = true; started = true; expecting = false; i++; continue; }
      if (c === '#' && !started) { while (i < command.length && command[i] !== '\n') i++; continue; }
      if ('(){}'.includes(c)) return null;
      if (c === '<' || c === '>' || c === '&' && next === '>') {
        if (started && /^\d+$/.test(word)) { word = ''; started = false; } else flushWord();
        if (pending) return null;
        let op = c; i++;
        if (command[i] === c || command[i] === '>' || command[i] === '|') op += command[i++];
        if (op === '<<' && command[i] === '-') op += command[i++];
        if (command[i] === '(' || command[i] === '<') return null;
        if (command[i] === '&') { word = '&'; started = true; i++; }
        pending = op; continue;
      }
      if (c === ';' || c === '|' || c === '&' || c === '\n') {
        if ((expecting || c !== '\n') && !started && !words.length && !redirects.length) return null;
        flushCommand();
        expecting = c === '|';
        if ((c === '&' || c === '|') && next === c) { expecting = true; i++; }
        i++;
        if (c === '\n' && docs.length) {
          for (const doc of docs.splice(0)) {
            const body = []; let found = false;
            while (i < command.length) {
              let end = command.indexOf('\n', i); if (end < 0) end = command.length;
              const line = command.slice(i, end); i = end + 1;
              if ((doc.tabs ? line.replace(/^\t+/, '') : line) === doc.delimiter) { found = true; break; }
              body.push(line);
            }
            if (!found) return null;
            if (doc.expand && !doc.shell) {
              const sub = parseShell('echo "' + body.join('\n').replace(/[\\"]/g, '\\$&') + '"', depth + 1);
              if (!sub) return null; nested.push(...sub.slice(1));
            }
            if (doc.shell) { const sub = parseShell(body.join('\n'), depth + 1); if (!sub) return null; nested.push(...sub); }
          }
        }
        continue;
      }
      if (/\s/.test(c)) { flushWord(); i++; continue; }
      expecting = false; word += c; started = true; i++;
    }
    if (quote || docs.length || expecting) return null;
    flushCommand();
    if (loops.length) return null;
    for (const item of commands) {
      if (['if', 'then', 'else', 'fi', 'while', 'until', 'case', 'esac', 'function', 'select'].includes(item.words[0])) return null;
    }
    return [...commands, ...nested];
  } catch { return null; }
}

function unwrap(words) {
  let a = [...words];
  while (a.length) {
    if (/^[A-Za-z_]\w*=/.test(a[0])) { a.shift(); continue; }
    const name = path.posix.basename(a[0]);
    if (['env', 'command', 'exec', 'nohup', 'time', 'nice', 'builtin'].includes(name)) {
      a.shift();
      while (a[0]?.startsWith('-')) {
        const option = a.shift();
        if (['-u', '--unset', '-C', '--chdir', '-n', '--adjustment'].includes(option)) a.shift();
      }
      continue;
    }
    break;
  }
  return a;
}

export function shellRisk(commands, { cwd, currentCwd = cwd, home, inside, hardDeny }, depth = 0) {
  if (depth > 16) return 'unknown';
  let current = currentCwd;
  const outside = value => {
    if (!value || /[$`]/.test(value)) return true;
    const target = value.replace(/^~(?=\/|$)/, home);
    const absolute = path.isAbsolute(target) ? target : path.resolve(current, target);
    return ![cwd, '/tmp', `${home}/.cache`, `${home}/.npm`].some(root => inside(absolute, root));
  };
  let risk = false;
  for (const item of commands) {
    const words = unwrap(item.words), cmd = path.posix.basename(words[0] || ''), args = words.slice(1);
    // Nested executions must obey the same hard-deny rules as top-level ones.
    if (hardDeny(words.map(w => "'" + w.replaceAll("'", "'\\''") + "'").join(' '), current)) return 'deny';
    if (item.redirects.some(p => p !== '/dev/null' && outside(p))) risk = true;
    if (!cmd) continue;
    if (/[$`]/.test(cmd)) return 'unknown';
    if (['npx', 'xargs'].includes(cmd) || ['npm', 'pnpm', 'yarn'].includes(cmd) && ['exec', 'dlx'].includes(args[0])) {
      const nestedWords = args.slice(['npx', 'xargs'].includes(cmd) ? 0 : 1);
      while (nestedWords[0]?.startsWith('-')) nestedWords.shift();
      const result = shellRisk([{ words: nestedWords, redirects: [] }], { cwd, currentCwd: current, home, inside, hardDeny }, depth + 1);
      if (result === 'deny' || result === 'unknown') return result;
      if (result === 'ask') risk = true;
    }
    if (cmd === 'cd') {
      const dest = args.find(a => !a.startsWith('-')) || home;
      current = /[$`]/.test(dest) ? '/__unknown_cwd__' : path.resolve(current, dest.replace(/^~(?=\/|$)/, home));
    }
    const shellCode = args.findIndex(a => /^-[^-]*c/.test(a));
    if (cmd === 'eval' || ['sh', 'bash', 'dash', 'zsh'].includes(cmd) && shellCode >= 0) {
      const sub = parseShell(cmd === 'eval' ? args.join(' ') : args[shellCode + 1]);
      if (!sub) return 'unknown';
      const result = shellRisk(sub, { cwd, currentCwd: current, home, inside, hardDeny }, depth + 1);
      if (result === 'deny' || result === 'unknown') return result;
      if (result === 'ask') risk = true;
    }
    if (['rm', 'rmdir', 'unlink', 'shred', 'truncate', 'tee'].includes(cmd) && args.filter(a => !a.startsWith('-')).some(outside)) risk = true;
    if (['sed', 'perl'].includes(cmd) && args.some(a => /^-[^-]*i/.test(a) || a.startsWith('--in-place'))) {
      // Expressions are harmless false positives here; positional file targets
      // outside the session need approval regardless of the expression used.
      if (args.filter(a => !a.startsWith('-')).some(outside)) risk = true;
    }
    if (cmd === 'dd' && args.some(a => a.startsWith('of=') && outside(a.slice(3)))) risk = true;
    if (cmd === 'find') {
      const firstOption = args.findIndex(a => a.startsWith('-'));
      const roots = args.slice(0, firstOption < 0 ? args.length : firstOption);
      if (args.includes('-delete') && roots.some(outside)) risk = true;
      const execute = args.findIndex(a => ['-exec', '-execdir', '-ok', '-okdir'].includes(a));
      if (execute >= 0) {
        const end = args.findIndex((a, i) => i > execute && [';', '+'].includes(a));
        if (end < 0) return 'unknown';
        const result = shellRisk([{ words: args.slice(execute + 1, end), redirects: [] }], { cwd, currentCwd: current, home, inside, hardDeny }, depth + 1);
        if (result === 'deny' || result === 'unknown') return result;
        if (result === 'ask') risk = true;
      }
    }
    if (['cp', 'mv', 'install', 'ln'].includes(cmd)) {
      const targets = args.filter(a => !a.startsWith('-'));
      if (outside(targets.at(-1)) || cmd === 'mv' && targets.some(outside)) risk = true;
    }
    if (cmd === 'git') {
      if (args.includes('push') || args.includes('rebase') || args.includes('--hard') || args.some(a => /^--force(?:-|=|$)/.test(a) || a === '-f') ||
          args.includes('clean') && args.some(a => /^-[^-]*[fd]/.test(a)) ||
          args.includes('checkout') && args.includes('--') || args.includes('branch') && args.includes('-D')) risk = true;
    }
    if (['npm', 'pnpm', 'yarn'].includes(cmd) && (args.includes('publish') || args.some(a => ['-g', '--global', 'global'].includes(a)))) risk = true;
    if (cmd === 'eas' && (['update', 'submit'].includes(args[0]) || args[0] === 'build' && args.some(a => a.startsWith('--auto-submit')))) risk = true;
    if (cmd === 'vercel' && args.some(a => a === '--prod' || a.startsWith('--prod=')) || cmd === 'firebase' && args.includes('deploy') ||
        cmd === 'gh' && (args.join(' ').includes('release create') || args.join(' ').includes('pr merge')) || cmd === 'docker' && args.includes('push')) risk = true;
    if (['curl', 'wget'].includes(cmd) && args.some((a, index) => /^--(?:data|upload-file|post-data|post-file|method)/.test(a) || /^-[^-]*[dFT]/.test(a) || /^-X(?:POST|PUT|DELETE|PATCH)$/i.test(a) || ['-X', '--request'].includes(a) && /^(POST|PUT|DELETE|PATCH)$/i.test(args[index + 1]))) risk = true;
    if (cmd === 'ssh' || ['scp', 'rsync'].includes(cmd) && args.some(a => /(?:\w@)?[^/]+:/.test(a))) risk = true;
    if (['apt', 'apt-get', 'dpkg'].includes(cmd)) risk = true;
    if (['pip', 'pip3', 'python', 'python3'].includes(cmd) && args.includes('install') && args.includes('--break-system-packages')) risk = true;
    if (['pkill', 'killall'].includes(cmd) || cmd === 'kill' && args.some(a => a === '1' || a === '-1')) risk = true;
    if (['psql', 'mysql', 'sqlite3'].includes(cmd)) {
      for (const statement of args.join(' ').split(';')) {
        if (/\b(DROP|TRUNCATE)\b/i.test(statement) || /\bDELETE\s+FROM\b/i.test(statement) && !/\bWHERE\b/i.test(statement)) risk = true;
      }
    }
  }
  if (commands.some(c => ['curl', 'wget'].includes(path.posix.basename(unwrap(c.words)[0] || ''))) &&
      commands.some(c => /^(?:sh|bash|dash|python[23]?)$/.test(path.posix.basename(unwrap(c.words)[0] || '')))) risk = true;
  return risk ? 'ask' : 'allow';
}
