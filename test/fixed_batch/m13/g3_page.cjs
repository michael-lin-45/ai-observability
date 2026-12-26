const { chromium } = require('D:/GitHub/ai-observability/observability/frontend/node_modules/playwright');
const fs = require('fs');
const http = require('http');
const path = require('path');
const crypto = require('crypto');

const [outJson, uiRootDir, backendPortStr, uiPortStr] = process.argv.slice(2);
const backendPort = Number(backendPortStr);
const uiPort = Number(uiPortStr);
const inputs = JSON.parse(fs.readFileSync(0, 'utf8'));
const base = `http://127.0.0.1:${uiPort}`;
const root = path.resolve(uiRootDir);
const sha = (b) => crypto.createHash('sha256').update(b).digest('hex');
const served = {};

const server = http.createServer((req, res) => {
  if (req.url.startsWith('/api/')) {
    const p = http.request(
      {
        hostname: '127.0.0.1',
        port: backendPort,
        method: req.method,
        path: req.url,
        headers: { ...req.headers, host: `127.0.0.1:${backendPort}` },
      },
      (r) => {
        res.writeHead(r.statusCode, r.headers);
        r.pipe(res);
      }
    );
    p.on('error', () => {
      res.writeHead(502);
      res.end();
    });
    req.pipe(p);
    return;
  }
  const url = new URL(req.url, base);
  const file = path.resolve(root, '.' + (url.pathname.startsWith('/assets/') ? url.pathname : '/index.html'));
  if (!file.startsWith(root + path.sep) || !fs.existsSync(file)) {
    res.writeHead(404);
    res.end();
    return;
  }
  const b = fs.readFileSync(file);
  served[path.relative(root, file).replace(/\\/g, '/')] = sha(b);
  const ct = { '.js': 'application/javascript', '.css': 'text/css', '.html': 'text/html' }[path.extname(file)] || 'application/octet-stream';
  res.writeHead(200, { 'Content-Type': ct });
  res.end(b);
});

async function run() {
  if (uiPort < 20700 || uiPort > 20989 || backendPort !== uiPort - 3) throw Error("port");
  await new Promise((resolve, reject) => server.once('error',reject).listen(uiPort,'127.0.0.1',resolve));
  const browser = await chromium.launch({headless:true, args:['--disable-background-networking']});
  const result = {served,views:[],pid:process.pid};
  try {
    const ctx=await browser.newContext({timezoneId:'Asia/Shanghai',locale:'zh-CN',viewport:{width:1536,height:960}});
    await ctx.route('**/*', route=>new URL(route.request().url()).origin===base ? route.continue() : route.abort());
    const csrf=(await (await ctx.request.get(base+'/api/v1/auth/csrf')).json()).data;
    const login=await ctx.request.post(base+'/api/v1/auth/login',{form:{username:inputs.user[0],password:inputs.user[1]},
      headers:{[csrf.headerName]:csrf.token},maxRedirects:0});
    result.login=login.status();
    if(!login.ok()) throw Error('login');
    const page=await ctx.newPage();
    await page.addInitScript(()=>localStorage.setItem('obs.locale','zh-CN'));
    const query=new URLSearchParams({metricId:'RUN-005',evidenceFrom:inputs.from,evidenceTo:inputs.to,evidenceStep:'5m'});
    for(const reload of [false,true]){
      const snap={reload,network:[],start:Date.now()};
      result.views.push(snap);
      const pending=[];
      function hit(res){
        if(!res.url().endsWith('/metrics/query/batch'))return;
        const q=res.request().postDataJSON();
        if(!q.metricIds?.includes('RUN-005'))return;
        pending.push(res.json().then(body=>snap.network.push({q,status:res.status(),code:body.code,
          meta:body.meta,row:body.data?.['RUN-005']})));
      }
      page.on('response',hit);
      if(reload)await page.reload({waitUntil:'domcontentloaded'});
      else await page.goto(base+'/catalog?'+query,{waitUntil:'domcontentloaded'});
      const panel=page.getByTestId('detail-modal-body');
      await panel.waitFor({state:'visible',timeout:15000});
      await page.waitForTimeout(900);
      snap.url=page.url();
      snap.title=await page.locator('.ant-modal-title').last().innerText({timeout:3000});
      snap.dom=await panel.innerText();
      snap.time= new Date(inputs.to).toLocaleString('zh-CN',{hour12:false,timeZone:'Asia/Shanghai'});
      snap.image=sha(await page.screenshot({path:outJson+(reload?'.reload.png':'.png')}));
      snap.end=Date.now();
      page.off('response',hit);
      await Promise.all(pending);
    }
    await ctx.close();
  } catch(e) {result.error=e.name;}
  finally {
    await browser.close();
    fs.writeFileSync(outJson,JSON.stringify(result),{flag:'wx'});
  }
}
run().catch(()=>{process.exitCode=1;}).finally(()=>{server.close();server.closeAllConnections();});
