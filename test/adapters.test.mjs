import assert from 'node:assert/strict';
import test from 'node:test';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import http from 'node:http';
import { createDaemon, agentLoggedIn } from '../daemon/turbo-android-d.mjs';

const tick = () => new Promise(resolve => setImmediate(resolve));
async function fixture(t, loggedIn = true) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'turbo-adapters-'));
  const children = [];
  const options = { token: 'app-secret', sessionsDir: path.join(dir, 'sessions'), auditPath: path.join(dir, 'audit'),
    mcpConfigPath: path.join(dir, 'missing.json'), agents: [{id:'codex',available:true}],
    isAgentLoggedIn: () => loggedIn,
    spawn(command, args, opts) {
      const child = new EventEmitter();
      Object.assign(child, { command, args, opts, stdin: new PassThrough(), stdout: new PassThrough(), stderr: new PassThrough(), exitCode: null, killed: false, sent: [],
        kill(signal) { this.signal = signal; this.killed = true; this.close(0); },
        close(code) { this.exitCode = code; this.emit('close', code); },
        receive(obj) { this.stdout.write(JSON.stringify(obj) + '\n'); } });
      let buffer = '';
      child.stdin.on('data', data => {
        buffer += data.toString();
        while (buffer.includes('\n')) {
          const end = buffer.indexOf('\n'); const line = buffer.slice(0,end); buffer=buffer.slice(end+1);
          try { child.sent.push(JSON.parse(line)); } catch {}
        }
      });
      children.push(child); return child;
    } };
  const daemon = createDaemon(options);
  const server = http.createServer(daemon.handleRequest);
  await new Promise(resolve => server.listen(0,'127.0.0.1',resolve));
  const url = `http://127.0.0.1:${server.address().port}`;
  async function request(route, body) {
    const res = await fetch(url+route, {method:body ? 'POST':'GET', headers:{Authorization:'Bearer app-secret','Content-Type':'application/json'}, ...(body ? {body:JSON.stringify(body)} : {})});
    return { status:res.status, body:await res.json() };
  }
  t.after(async () => {
    for (const c of children) { if(c.exitCode === null)c.kill('SIGINT'); c.stdin.destroy(); c.stdout.destroy(); c.stderr.destroy(); }
    server.closeAllConnections(); await new Promise(resolve=>server.close(resolve)); fs.rmSync(dir,{recursive:true,force:true});
  });
  const {body:session} = await request('/api/sessions',{agent:'codex',cwd:dir});
  const s = daemon.sessions.get(session.id);
  const send = text => request(`/api/sessions/${s.id}/messages`,{text});
  async function handshake(child = children.at(-1), resume = false) {
    const init = child.sent.find(x=>x.method==='initialize'); assert.ok(init);
    child.receive({id:init.id,result:{}}); await tick();
    const thread = child.sent.find(x=>x.method===(resume?'thread/resume':'thread/start')); assert.ok(thread);
    assert.equal(thread.params.sandbox,'danger-full-access');
    if(resume)assert.equal(thread.params.threadId,'thread-123');
    child.receive({id:thread.id,result:{thread:{id:'thread-123'}}}); await tick();
    const turn=child.sent.find(x=>x.method==='turn/start'); assert.ok(turn);
    child.receive({id:turn.id,result:{turn:{id:'turn-1'}}}); await tick();
    return child;
  }
  return {dir,options,daemon,s,children,request,send,handshake};
}

for (const decision of ['allow','deny']) test(`Codex RPC full turn, ${decision} command approval, persistence and resume`, async t => {
  const f=await fixture(t); await f.send('Xin chào'); const c=await f.handshake();
  assert.equal(c.opts.env.HOME,'/home/thanh'); assert.equal(c.opts.env.TMPDIR,'/tmp');
  assert.equal(c.opts.env.TURBO_SESSION_ID,f.s.id);
  assert.ok(!c.args.join(' ').includes(c.opts.env.TURBO_ANDROID_TOKEN));
  assert.ok(!Object.values(c.opts.env).includes('app-secret'));
  assert.ok(c.args.includes('mcp_servers.android.env_vars=["TURBO_ANDROID_TOKEN","TURBO_SESSION_ID"]'));
  c.receive({method:'item/agentMessage/delta',params:{delta:'Xin '}});
  c.receive({method:'item/completed',params:{item:{type:'agentMessage',id:'msg',text:'Xin chào'}}});
  c.receive({method:'item/started',params:{item:{type:'commandExecution',id:'cmd',command:'git push origin main'}}});
  c.receive({id:'approval-7',method:'item/commandExecution/requestApproval',params:{itemId:'cmd',command:'git push origin main'}});
  await tick();
  const approval=f.s.events.find(e=>e.type==='approval_request'); assert.equal(approval.tool,'Bash');
  await f.request(`/api/approvals/${approval.approvalId}`,{decision}); await tick();
  assert.deepEqual(c.sent.find(x=>x.id==='approval-7').result,{decision:decision==='allow'?'accept':'decline'});
  c.receive({method:'item/completed',params:{item:{type:'commandExecution',id:'cmd',command:'git push origin main',status:decision==='allow'?'completed':'declined',exitCode:decision==='allow'?0:1,aggregatedOutput:'done'}}});
  c.receive({method:'thread/tokenUsage/updated',params:{tokenUsage:{last:{inputTokens:12,outputTokens:4,cachedInputTokens:2}}}});
  c.receive({method:'turn/completed',params:{turn:{id:'turn-1',status:'completed'}}}); await tick();
  assert.equal(f.s.state,'idle'); assert.equal(f.s.events.find(e=>e.type==='tool_result').ok,decision==='allow');
  assert.equal(f.s.events.find(e=>e.type==='result').inputTokens,12);
  assert.deepEqual(f.s.events.filter(e=>e.type==='assistant_text').map(e=>e.partial),[true,false]);
  assert.equal(f.s.vendorSessionIds.codex,'thread-123');
  const reloaded=createDaemon(f.options); assert.equal(reloaded.sessions.get(f.s.id).vendorSessionIds.codex,'thread-123');
  c.close(0); await f.send('Tiếp tục'); await f.handshake(undefined,true);
});

test('file changes ask with retained paths; STOP cancels approval and interrupts before killing', async t => {
  const f=await fixture(t); await f.send('edit'); const c=await f.handshake();
  c.receive({method:'item/started',params:{item:{type:'fileChange',id:'file',changes:[{path:'/home/thanh/other-project/a',diff:'x'}]}}});
  c.receive({id:99,method:'item/fileChange/requestApproval',params:{itemId:'file'}}); await tick();
  const approval=f.s.events.find(e=>e.type==='approval_request'); assert.equal(approval.input.changes[0].path,'/home/thanh/other-project/a');
  await f.request(`/api/sessions/${f.s.id}/stop`,{}); await tick();
  assert.equal(f.daemon.pendingApprovals.size,0); assert.equal(f.s.state,'idle'); assert.equal(c.signal,'SIGINT');
  assert.ok(c.sent.some(x=>x.method==='turn/interrupt'));
  c.receive({method:'item/agentMessage/delta',params:{delta:'late'}}); await tick();
  assert.ok(!f.s.events.some(e=>e.text==='late'));
});

test('file approval allow is sent as accept', async t => {
  const f=await fixture(t); await f.send('edit'); const c=await f.handshake();
  c.receive({id:99,method:'item/fileChange/requestApproval',params:{itemId:'file'}}); await tick();
  const a=f.s.events.find(e=>e.type==='approval_request');
  await f.request(`/api/approvals/${a.approvalId}`,{decision:'allow'}); await tick();
  assert.deepEqual(c.sent.find(x=>x.id===99).result,{decision:'accept'});
});

test('missing login emits exactly one Vietnamese error and never spawns', async t => {
  const f=await fixture(t,false); assert.equal((await f.send('hi')).status,202);
  assert.equal(f.children.length,0); const errors=f.s.events.filter(e=>e.type==='error');
  assert.equal(errors.length,1); assert.match(errors[0].message,/Codex chưa đăng nhập.*codex login/);
  assert.equal((await f.request('/api/health')).body.agents[0].loggedIn,false);
  for(const [agent,file] of Object.entries({claude:'.claude/.credentials.json',codex:'.codex/auth.json',agy:'.gemini/antigravity-cli/antigravity-oauth-token',})) {
    assert.equal(agentLoggedIn(agent,f.dir),false); const target=path.join(f.dir,file);fs.mkdirSync(path.dirname(target),{recursive:true});fs.writeFileSync(target,'{}');assert.equal(agentLoggedIn(agent,f.dir),true);
  }
  // OpenCode is usable with free models and no account.
  assert.equal(agentLoggedIn('opencode',f.dir),true);
});

test('unsupported app-server falls back to JSONL exec, closes stdin, resumes thread', async t => {
  const f=await fixture(t); await f.send('hi'); const first=f.children[0];
  first.stderr.write("error: unrecognized subcommand 'app-server'");first.close(2);await tick();
  const c=f.children[1]; assert.ok(c.args.includes('exec'));assert.ok(c.args.includes('--sandbox')); assert.equal(c.stdin.writableEnded,true);
  assert.ok(f.s.events.some(e=>e.type==='status' && e.detail.includes('không hỏi duyệt được')));
  c.receive({type:'thread.started',thread_id:'thread-123'});
  c.receive({type:'item.started',item:{type:'command_execution',id:'exec-command',command:'ls'}});
  c.receive({type:'item.completed',item:{type:'command_execution',id:'exec-command',command:'ls',exit_code:0,aggregated_output:'hello'}});
  c.receive({type:'item.completed',item:{type:'agent_message',id:'a',text:'Xong'}});
  c.receive({type:'turn.completed',usage:{input_tokens:9,output_tokens:3}});await tick();c.close(0);
  assert.equal(f.s.state,'idle'); assert.equal(f.s.events.find(e=>e.type==='result').outputTokens,3);
  await f.send('again'); assert.ok(f.children[2].args.includes('resume')); assert.ok(f.children[2].args.includes('thread-123'));
});

test('STOP during initialize cannot launch a delayed turn or fallback', async t => {
  const f=await fixture(t);await f.send('hi');const c=f.children[0];
  await f.request(`/api/sessions/${f.s.id}/stop`,{});
  c.receive({id:1,result:{}});await tick();
  assert.equal(f.children.length,1); assert.ok(!c.sent.some(x=>x.method==='turn/start'));assert.equal(f.s.state,'idle');
});

test('RPC errors and unexpected exit fail once without replaying a turn', async t => {
  const f=await fixture(t); await f.send('hi');const c=f.children[0];
  c.receive({id:1,error:{code:-32603,message:'Authentication expired'}});await tick();
  assert.equal(f.s.events.filter(e=>e.type==='error').length,1);assert.equal(f.children.length,1);
});

test('busy Codex rejects overlapping messages and hard-denied commands never reach approval UI', async t => {
  const f=await fixture(t); await f.send('first'); const c=await f.handshake();
  assert.equal((await f.send('second')).status,409);
  c.receive({id:'blocked',method:'item/commandExecution/requestApproval',params:{itemId:'bad',command:'rm -rf /'}});await tick();
  assert.deepEqual(c.sent.find(x=>x.id==='blocked').result,{decision:'decline'});
  assert.equal(f.daemon.pendingApprovals.size,0);
});

test('Claude adapter persists legacy resume IDs and keeps stream input behavior', async t => {
  const f=await fixture(t);
  const {body:created}=await f.request('/api/sessions',{agent:'claude',cwd:f.dir});
  const route=`/api/sessions/${created.id}`;
  await f.request(route+'/messages',{text:'hello'});const c=f.children.at(-1);
  assert.equal(c.sent[0].message.content[0].text,'hello');
  c.receive({type:'system',subtype:'init',session_id:'claude-123'});await tick();
  const s=f.daemon.sessions.get(created.id);assert.equal(s.vendorSessionIds.claude,'claude-123');
  await f.request(route+'/stop',{});
  await f.request(route+'/messages',{text:'continue'});
  assert.ok(f.children.at(-1).args.includes('--resume'));assert.ok(f.children.at(-1).args.includes('claude-123'));
  const oldFile=path.join(f.options.sessionsDir,'legacy.jsonl');
  fs.writeFileSync(oldFile,JSON.stringify({_meta:true,claudeSessionId:'old-id'})+'\n');
  const restored=createDaemon(f.options).sessions.get('legacy');
  assert.equal(restored.vendorSessionIds.claude,'old-id');
});

test('event cache is capped and SSE replay reads older events from disk', async t => {
  const f=await fixture(t);
  for(let i=0;i<510;i++)f.daemon.emitEvent(f.s,{type:'assistant_text',text:String(i),partial:false});
  assert.equal(f.s.events.length,500);
  assert.equal(createDaemon(f.options).sessions.get(f.s.id).events.length,500);
  const output=[];const req=new EventEmitter();Object.assign(req,{headers:{authorization:'Bearer app-secret',host:'localhost'},url:`/api/sessions/${f.s.id}/events?after=0`,method:'GET'});
  const res={writeHead(){},write(chunk){output.push(chunk);}};
  await f.daemon.handleRequest(req,res);req.emit('close');
  assert.equal(output.length,510);assert.equal(JSON.parse(output[0].slice(6)).text,'0');
});
