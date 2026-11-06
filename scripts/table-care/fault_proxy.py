"""Loopback-only, opt-in fault injection. Forward only to the isolated 8084 backend.

Device reverse is temporarily pointed at 8086 by the QA operator. A dropped write
response is injected only AFTER the real backend has returned; it never retries.
"""
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from pathlib import Path
import json, socket, threading, time, urllib.request, urllib.error

ROOT=Path(__file__).resolve().parents[2]
OUT=ROOT/'.local/table-care-stageC-20261102'
OUT.mkdir(parents=True,exist_ok=True)
LOCK=threading.Lock()
STATE={'dropNextReplace':False,'offlineCare':False}

def log(event):
    with LOCK:
        with (OUT/'proxy-events.jsonl').open('a',encoding='utf-8') as f:
            f.write(json.dumps(dict(time=time.time(),**event),ensure_ascii=False)+'\n')

class Proxy(BaseHTTPRequestHandler):
    def log_message(self,*args): pass
    def reply(self,status,data):
        self.send_response(status); self.send_header('Content-Type','application/json; charset=utf-8')
        self.send_header('Content-Length',str(len(data))); self.send_header('Connection','close')
        self.end_headers(); self.wfile.write(data); self.wfile.flush(); self.close_connection=True
    def handle_request(self):
        body=self.rfile.read(int(self.headers.get('Content-Length','0')))
        if self.path in ('/__control','/api/v1/__qa_control'):
            if self.command=='POST':
                values=json.loads(body)
                with LOCK:
                    for name in STATE:
                        if name in values: STATE[name]=bool(values[name])
                log({'control':dict(STATE)})
            self.reply(200,json.dumps(STATE).encode()); return
        if not self.path.startswith('/api/v1/'):
            self.reply(400,b'{"message":"QA proxy only supports API v1"}'); return
        if STATE['offlineCare'] and self.command=='GET' and '/care' in self.path:
            log({'fault':'offline-care','path':self.path})
            self.reply(503,json.dumps({'message':'网络中断演练，请恢复连接后重新读取草稿'},ensure_ascii=False).encode()); return
        request=urllib.request.Request('http://127.0.0.1:8084'+self.path,data=body if body else None,
            method=self.command,headers={'Content-Type':self.headers.get('Content-Type','application/json')})
        try:
            with urllib.request.urlopen(request,timeout=35) as response:
                data=response.read(); status=response.status
        except urllib.error.HTTPError as response:
            status=response.code; data=response.read()
        except Exception as error:
            self.reply(502,json.dumps({'message':str(error)}).encode()); return
        payload=json.loads(body) if body and 'json' in self.headers.get('Content-Type','') else {}
        action=payload.get('action')
        event={'method':self.command,'path':self.path,'status':status,'action':action,'operationKey':payload.get('operationKey')}
        with LOCK:
            drop=STATE['dropNextReplace'] and self.command=='POST' and action=='REPLACE' and 200<=status<300
            if drop: STATE['dropNextReplace']=False
        event['responseDropped']=drop; log(event)
        if drop:
            self.close_connection=True
            try: self.connection.shutdown(socket.SHUT_RDWR)
            except OSError: pass
            self.connection.close(); return
        self.reply(status,data)
    do_GET=handle_request
    do_POST=handle_request
    do_PUT=handle_request

if __name__=='__main__':
    ThreadingHTTPServer(('127.0.0.1',8086),Proxy).serve_forever()
