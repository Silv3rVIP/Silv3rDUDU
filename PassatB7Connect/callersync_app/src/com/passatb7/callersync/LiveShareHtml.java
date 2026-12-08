package com.passatb7.callersync;

/**
 * Generates a standalone self-contained HTML "Follow My Drive" encrypted live map viewer
 * using browser WebCrypto AES-256-GCM + EMQX WSS (:8084) + Leaflet OpenStreetMap (zero backend required!).
 */
public final class LiveShareHtml {
    private LiveShareHtml() {}

    public static String build(String shareToken) {
        String topic = RemoteCrypto.topicPrefix("share:" + shareToken) + "/live";
        return "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>VW Passat B7 · Follow My Drive</title>"
                + "<link rel='stylesheet' href='https://unpkg.com/leaflet@1.9.4/dist/leaflet.css' crossorigin='anonymous'/>"
                + "<script src='https://unpkg.com/leaflet@1.9.4/dist/leaflet.js' crossorigin='anonymous'></script>"
                + "<style>html,body{margin:0;height:100%;background:#0a0f18;color:#e2e8f0;font-family:system-ui}"
                + "#hud{position:fixed;top:10px;left:10px;right:10px;z-index:999;background:rgba(12,19,32,.92);"
                + "padding:10px 14px;border-radius:14px;border:1px solid #334155}"
                + "#map{width:100%;height:100%}.leaflet-tile-pane{filter:invert(92%) hue-rotate(180deg)}</style></head><body>"
                + "<div id='hud'><b>VW Passat B7 · Live E2E Tracker</b><div id='st'>Connecting EMQX WSS...</div></div>"
                + "<div id='map'></div><script>"
                + "const TOK=" + org.json.JSONObject.quote(shareToken) + ", TOP=" + org.json.JSONObject.quote(topic) + ";"
                + "const map=L.map('map').setView([44.0,17.8],12);"
                + "L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19}).addTo(map);"
                + "let mk, line=L.polyline([],{color:'#38bdf8',weight:4}).addTo(map);"
                + "function encU8(s){return new TextEncoder().encode(s);}"
                + "function varLen(n){const a=[];do{let d=n%128;n=Math.floor(n/128);if(n>0)d|=128;a.push(d);}while(n>0);return a;}"
                + "async function getKey(){const base=await crypto.subtle.importKey('raw',encU8(TOK),'PBKDF2',false,['deriveKey']);"
                + "return crypto.subtle.deriveKey({name:'PBKDF2',salt:encU8('pb7_aes_v2:live_share'),iterations:15000,hash:'SHA-256'},base,{name:'AES-GCM',length:256},false,['decrypt']);}"
                + "async function run(){const key=await getKey();const ws=new WebSocket('wss://broker.emqx.io:8084/mqtt','mqtt');"
                + "ws.binaryType='arraybuffer';ws.onopen=()=>{st.textContent='Live Connected (Waiting GPS)';"
                + "const cid=encU8('web_'+Math.floor(Math.random()*1e6));const rem=10+2+cid.length;"
                + "ws.send(new Uint8Array([0x10,...varLen(rem),0,4,77,81,84,84,4,2,0,45,(cid.length>>8),cid.length&255,...cid]));"
                + "const tb=encU8(TOP);const r2=2+2+tb.length+1;"
                + "ws.send(new Uint8Array([0x82,...varLen(r2),0,1,(tb.length>>8),tb.length&255,...tb,0]));};"
                + "ws.onmessage=async(e)=>{const u=new Uint8Array(e.data);if((u[0]&0xF0)!==0x30)return;"
                + "let p=1,b;do{b=u[p++];}while((b&128)!==0);const tl=(u[p]<<8)|u[p+1];p+=2+tl;"
                + "if((u[0]&6)!==0)p+=2;const blob=u.slice(p);if(blob.length<28)return;"
                + "try{const pt=await crypto.subtle.decrypt({name:'AES-GCM',iv:blob.slice(0,12),additionalData:encU8('live_share')},key,blob.slice(12));"
                + "const d=JSON.parse(new TextDecoder().decode(pt));"
                + "if(d.lat||d.lon){if(!mk)mk=L.circleMarker([d.lat,d.lon],{radius:9,color:'#fff',weight:3,fillColor:'#22c55e',fillOpacity:1}).addTo(map);"
                + "else mk.setLatLng([d.lat,d.lon]);line.addLatLng([d.lat,d.lon]);map.panTo([d.lat,d.lon]);}"
                + "st.textContent=Math.round(d.spd||0)+' km/h · '+(d.zone||'On Road')+' · '+new Date(d.ts).toLocaleTimeString();"
                + "}catch(_){}};setInterval(()=>{if(ws.readyState===1)ws.send(new Uint8Array([0xC0,0]));},30000);}run();"
                + "</script></body></html>";
    }
}
