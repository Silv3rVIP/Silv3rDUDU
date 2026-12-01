package com.passatb7.callersync;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.util.Base64;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import java.io.File;
import java.io.FileInputStream;
import java.util.Locale;

/**
 * Interactive offline 3D Car Showroom & WebGL Mesh Viewer (.glb / .gltf / .obj / .stl)
 * inside Phone Assistant Garage tab. Zero CDN dependency — runs 100% offline.
 */
public final class Car3DWebHelper {
    private Car3DWebHelper() {}

    @SuppressLint("SetJavaScriptEnabled")
    public static void init(final WebView wv, final Context ctx) {
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowFileAccessFromFileURLs(true);
        wv.setBackgroundColor(Color.parseColor("#070B12"));
        wv.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                pushSavedMedia(view, ctx);
            }
        });
        wv.loadDataWithBaseURL("file:///android_asset/car/", HTML, "text/html", "utf-8", null);
    }

    public static void pushSavedMedia(WebView wv, Context ctx) {
        if (wv == null || ctx == null) return;
        File dir = new File(ctx.getFilesDir(), "car_media");
        String front = uriOrAsset(dir, "slot_front.jpg", "car_front.jpg");
        String rear = uriOrAsset(dir, "slot_rear.jpg", "car_rear.jpg");
        String side = uriOrAsset(dir, "slot_side.png", "car_side.png");
        String top = uriOrAsset(dir, "slot_top.png", "car_top.png");
        String topOpen = uriOrAsset(dir, "slot_top_open.png", "car_top_open.png");
        String js = String.format(Locale.US, "if(window.setCarImages)setCarImages(%s,%s,%s,%s,%s);",
                q(front), q(rear), q(side), q(top), q(topOpen));
        wv.evaluateJavascript(js, null);

        File[] fs = dir.exists() ? dir.listFiles() : null;
        if (fs != null) {
            for (File f : fs) {
                String n = f.getName().toLowerCase(Locale.US);
                if (n.startsWith("custom_model.") && (n.endsWith(".glb") || n.endsWith(".obj") || n.endsWith(".stl"))) {
                    loadModelFileIntoWebView(wv, f);
                    break;
                }
            }
        }
    }

    public static void loadModelFileIntoWebView(WebView wv, File f) {
        if (wv == null || f == null || !f.isFile() || f.length() > 16 * 1024 * 1024L) return;
        try {
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream fis = new FileInputStream(f)) {
                int off = 0, n;
                while (off < buf.length && (n = fis.read(buf, off, buf.length - off)) > 0) off += n;
            }
            String b64 = Base64.encodeToString(buf, Base64.NO_WRAP);
            String name = f.getName().toLowerCase(Locale.US);
            String ext = name.endsWith(".glb") ? "glb" : (name.endsWith(".obj") ? "obj" : "stl");
            wv.evaluateJavascript("if(window.loadModelB64)loadModelB64(" + q(ext) + "," + q(b64) + ");", null);
        } catch (Throwable ignored) {}
    }

    public static void setDoorsState(WebView wv, boolean anyOpen) {
        if (wv == null) return;
        wv.evaluateJavascript("if(window.setDoorsOpen)setDoorsOpen(" + (anyOpen ? "true" : "false") + ");", null);
    }

    private static String uriOrAsset(File dir, String customName, String assetName) {
        File f = new File(dir, customName);
        if (f.isFile() && f.length() > 200) return "file://" + f.getAbsolutePath() + "?t=" + f.lastModified();
        return "file:///android_asset/car/" + assetName;
    }

    private static String q(String s) {
        return "'" + (s == null ? "" : s.replace("\\", "\\\\").replace("'", "\\'")) + "'";
    }

    private static final String HTML = "<!doctype html><html><head><meta charset='utf-8'>"
            + "<meta name='viewport' content='width=device-width,initial-scale=1,user-scalable=no'>"
            + "<style>*{box-sizing:border-box;user-select:none}body{margin:0;background:radial-gradient(circle at 50% 35%,#15233b 0%,#070b12 75%);color:#e2e8f0;font-family:system-ui;overflow:hidden;height:100vh;display:flex;flex-direction:column}"
            + "#stage{position:relative;flex:1;display:flex;align-items:center;justify-content:center;overflow:hidden;touch-action:none}"
            + "#gl{position:absolute;inset:0;width:100%;height:100%;display:none}"
            + "#photoWrap{position:relative;width:100%;height:100%;display:flex;align-items:center;justify-content:center;perspective:900px}"
            + "#carImg{max-width:88%;max-height:84%;object-fit:contain;filter:drop-shadow(0 16px 24px rgba(0,0,0,.78));transition:transform .25s ease,opacity .2s}"
            + ".ring{position:absolute;width:240px;height:66px;bottom:14px;border-radius:50%;border:2px solid rgba(56,189,248,.35);box-shadow:0 0 28px rgba(37,99,235,.25) inset;pointer-events:none}"
            + ".hud{display:flex;gap:5px;padding:7px 8px;background:rgba(11,18,32,.92);border-top:1px solid #1e2d42;flex-wrap:wrap;justify-content:center}"
            + "button{background:#1e293b;color:#e2e8f0;border:1px solid #334155;border-radius:8px;padding:5px 9px;font-size:11px;font-weight:700}"
            + "button.on{background:#2563eb;border-color:#60a5fa;color:#fff}"
            + "#badge{position:absolute;top:8px;left:10px;background:rgba(15,23,42,.82);border:1px solid #26354d;border-radius:99px;padding:3px 9px;font-size:10px;color:#38bdf8;font-weight:700}"
            + "</style></head><body>"
            + "<div id='stage'><div id='badge'>360° PASSAT B7 STUDIO</div><div class='ring'></div>"
            + "<canvas id='gl'></canvas>"
            + "<div id='photoWrap'><img id='carImg' src='car_side.png'/></div></div>"
            + "<div class='hud'>"
            + "<button id='bSide' class='on' onclick=\"setAngle('side')\">Side</button>"
            + "<button id='bFront' onclick=\"setAngle('front')\">Front</button>"
            + "<button id='bRear' onclick=\"setAngle('rear')\">Rear</button>"
            + "<button id='bTop' onclick=\"setAngle('top')\">Top</button>"
            + "<button id='bDoors' onclick=\"toggleDoors()\">Doors: Closed</button>"
            + "<button id='bSpin' onclick=\"toggleSpin()\">360° Spin</button>"
            + "<button id='bMesh' style='display:none' onclick=\"toggleMode()\">3D Mesh</button>"
            + "</div><script>"
            + "var IMGS={side:'car_side.png',front:'car_front.jpg',rear:'car_rear.jpg',top:'car_top.png',top_open:'car_top_open.png'};"
            + "var ANGLES=['side','front','rear','top']; var curAngle='side', doorsOpen=false, spinning=false, meshMode=false, hasMesh=false;"
            + "var rotY=0.5, rotX=0.25, zoom=1.0, flip=1, drag=false, lx=0, ly=0;"
            + "function setCarImages(f,r,s,t,to){IMGS.front=f;IMGS.rear=r;IMGS.side=s;IMGS.top=t;IMGS.top_open=to;applyPhoto();}"
            + "function setDoorsOpen(o){doorsOpen=!!o;bDoors.textContent=doorsOpen?'Doors: Open':'Doors: Closed';if(doorsOpen){bDoors.className='on';setAngle('top');}else{bDoors.className='';applyPhoto();}}"
            + "function toggleDoors(){setDoorsOpen(!doorsOpen);}"
            + "function setAngle(a){curAngle=a;meshMode=false;gl.style.display='none';photoWrap.style.display='flex';"
            + "['bSide','bFront','bRear','bTop'].forEach(function(id){document.getElementById(id).className='';});"
            + "document.getElementById('b'+a.charAt(0).toUpperCase()+a.slice(1)).className='on';"
            + "if(a!=='side')flip=1; applyPhoto();}"
            + "function applyPhoto(){var key=(curAngle==='top'&&doorsOpen)?'top_open':curAngle;carImg.src=IMGS[key]||IMGS.side;"
            + "carImg.style.transform='scaleX('+flip+') scale('+zoom.toFixed(2)+') rotateY('+(Math.sin(rotY)*18).toFixed(1)+'deg)';"
            + "badge.textContent=curAngle.toUpperCase()+(doorsOpen&&curAngle==='top'?' · DOORS OPEN':'')+' · PASSAT B7';}"
            + "function toggleSpin(){spinning=!spinning;bSpin.className=spinning?'on':'';}"
            + "function toggleMode(){if(!hasMesh)return;meshMode=!meshMode;gl.style.display=meshMode?'block':'none';photoWrap.style.display=meshMode?'none':'flex';"
            + "bMesh.className=meshMode?'on':'';badge.textContent=meshMode?'INTERACTIVE WEBGL 3D MESH':'360° PASSAT B7 STUDIO';}"
            + "setInterval(function(){if(!spinning)return;if(meshMode){rotY+=0.025;}else{var idx=(ANGLES.indexOf(curAngle)+1)%ANGLES.length;setAngle(ANGLES[idx]);}},meshMode?30:1800);"
            + "stage.addEventListener('pointerdown',function(e){drag=true;lx=e.clientX;ly=e.clientY;});"
            + "window.addEventListener('pointerup',function(){drag=false;});"
            + "stage.addEventListener('pointermove',function(e){if(!drag)return;var dx=e.clientX-lx,dy=e.clientY-ly;lx=e.clientX;ly=e.clientY;"
            + "if(meshMode){rotY+=dx*0.012;rotX=Math.max(-1.4,Math.min(1.4,rotX+dy*0.01));}else{rotY+=dx*0.02;if(Math.abs(dx)>28){var i=ANGLES.indexOf(curAngle);setAngle(ANGLES[(i+(dx>0?1:3))%4]);lx=e.clientX;}applyPhoto();}});"
            + "stage.addEventListener('wheel',function(e){e.preventDefault();zoom=Math.max(0.4,Math.min(2.8,zoom-(e.deltaY>0?0.12:-0.12)));if(!meshMode)applyPhoto();},{passive:false});"
            // Embedded lightweight WebGL 3D Mesh renderer (.glb / .obj / .stl)
            + "var glCtx=null,prog=null,vBuf=null,nBuf=null,vCount=0;"
            + "function initGl(){if(glCtx)return glCtx;glCtx=gl.getContext('webgl')||gl.getContext('experimental-webgl');if(!glCtx)return null;"
            + "var vs='attribute vec3 p;attribute vec3 n;uniform mat4 m;varying vec3 vN;void main(){vN=mat3(m)*n;gl_Position=m*vec4(p,1.0);}';"
            + "var fs='precision mediump float;varying vec3 vN;void main(){vec3 l=normalize(vec3(0.5,0.8,0.6));float d=max(dot(normalize(vN),l),0.18);vec3 c=vec3(0.22,0.52,0.92)*d+vec3(0.08,0.12,0.18);gl_FragColor=vec4(c,1.0);}';"
            + "function sh(t,s){var o=glCtx.createShader(t);glCtx.shaderSource(o,s);glCtx.compileShader(o);return o;}"
            + "prog=glCtx.createProgram();glCtx.attachShader(prog,sh(glCtx.VERTEX_SHADER,vs));glCtx.attachShader(prog,sh(glCtx.FRAGMENT_SHADER,fs));glCtx.linkProgram(prog);glCtx.useProgram(prog);"
            + "glCtx.enable(glCtx.DEPTH_TEST);requestAnimationFrame(drawGl);return glCtx;}"
            + "function drawGl(){requestAnimationFrame(drawGl);if(!glCtx||!meshMode||vCount<=0)return;"
            + "var w=gl.clientWidth,h=gl.clientHeight;if(gl.width!==w||gl.height!==h){gl.width=w;gl.height=h;glCtx.viewport(0,0,w,h);}"
            + "glCtx.clearColor(0.03,0.05,0.09,1);glCtx.clear(glCtx.COLOR_BUFFER_BIT|glCtx.DEPTH_BUFFER_BIT);"
            + "var cy=Math.cos(rotY),sy=Math.sin(rotY),cx=Math.cos(rotX),sx=Math.sin(rotX),asp=w/Math.max(1,h),sc=zoom/Math.max(1,asp);"
            + "var m=[cy*sc,sx*sy*sc,-cx*sy*sc,0, 0,cx*sc*asp,sx*sc*asp,0, sy*sc,-sx*cy*sc,cx*cy*sc,0, 0,0,0,1];"
            + "glCtx.uniformMatrix4fv(glCtx.getUniformLocation(prog,'m'),false,new Float32Array(m));"
            + "var lp=glCtx.getAttribLocation(prog,'p'),ln=glCtx.getAttribLocation(prog,'n');"
            + "glCtx.bindBuffer(glCtx.ARRAY_BUFFER,vBuf);glCtx.enableVertexAttribArray(lp);glCtx.vertexAttribPointer(lp,3,glCtx.FLOAT,false,0,0);"
            + "glCtx.bindBuffer(glCtx.ARRAY_BUFFER,nBuf);glCtx.enableVertexAttribArray(ln);glCtx.vertexAttribPointer(ln,3,glCtx.FLOAT,false,0,0);"
            + "glCtx.drawArrays(glCtx.TRIANGLES,0,vCount);}"
            + "function setMesh(pos,norm){if(!pos||pos.length<9)return;initGl();var mn=[1e9,1e9,1e9],mx=[-1e9,-1e9,-1e9];"
            + "for(var i=0;i<pos.length;i++){var a=i%3;if(pos[i]<mn[a])mn[a]=pos[i];if(pos[i]>mx[a])mx[a]=pos[i];}"
            + "var cx=(mn[0]+mx[0])/2,cy=(mn[1]+mx[1])/2,cz=(mn[2]+mx[2])/2,span=Math.max(mx[0]-mn[0],mx[1]-mn[1],mx[2]-mn[2])||1,sc=1.55/span;"
            + "for(var i=0;i<pos.length;i+=3){pos[i]=(pos[i]-cx)*sc;pos[i+1]=(pos[i+1]-cy)*sc;pos[i+2]=(pos[i+2]-cz)*sc;}"
            + "vBuf=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ARRAY_BUFFER,vBuf);glCtx.bufferData(glCtx.ARRAY_BUFFER,new Float32Array(pos),glCtx.STATIC_DRAW);"
            + "nBuf=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ARRAY_BUFFER,nBuf);glCtx.bufferData(glCtx.ARRAY_BUFFER,new Float32Array(norm),glCtx.STATIC_DRAW);"
            + "vCount=pos.length/3;hasMesh=true;bMesh.style.display='inline-block';meshMode=true;gl.style.display='block';photoWrap.style.display='none';"
            + "bMesh.className='on';badge.textContent='3D MODEL LOADED ('+(vCount/3|0)+' TRIS)';}"
            + "function loadModelB64(ext,b64){var bin=atob(b64),u8=new Uint8Array(bin.length);for(var i=0;i<bin.length;i++)u8[i]=bin.charCodeAt(i);"
            + "if(ext==='stl')parseStl(u8);else if(ext==='obj')parseObj(new TextDecoder().decode(u8));else if(ext==='glb')parseGlb(u8);}"
            + "function pushTri(outP,outN,ax,ay,az,bx,by,bz,cx,cy,cz){outP.push(ax,ay,az,bx,by,bz,cx,cy,cz);"
            + "var ux=bx-ax,uy=by-ay,uz=bz-az,vx=cx-ax,vy=cy-ay,vz=cz-az;"
            + "var nx=uy*vz-uz*vy,ny=uz*vx-ux*vz,nz=ux*vy-uy*vx,l=Math.hypot(nx,ny,nz)||1;nx/=l;ny/=l;nz/=l;outN.push(nx,ny,nz,nx,ny,nz,nx,ny,nz);}"
            + "function parseStl(u8){var pos=[],nrm=[],dv=new DataView(u8.buffer),n=dv.byteLength>84?dv.getUint32(80,true):0;"
            + "if(84+n*50===dv.byteLength){for(var i=0;i<n;i++){var o=84+i*50;"
            + "pushTri(pos,nrm,dv.getFloat32(o+12,true),dv.getFloat32(o+16,true),dv.getFloat32(o+20,true),"
            + "dv.getFloat32(o+24,true),dv.getFloat32(o+28,true),dv.getFloat32(o+32,true),dv.getFloat32(o+36,true),dv.getFloat32(o+40,true),dv.getFloat32(o+44,true));}"
            + "}else{var txt=new TextDecoder().decode(u8),m,re=/vertex\\s+([-+\\d.eE]+)\\s+([-+\\d.eE]+)\\s+([-+\\d.eE]+)/g,pts=[];"
            + "while((m=re.exec(txt))!==null){pts.push(+m[1],+m[2],+m[3]);if(pts.length===9){pushTri(pos,nrm,pts[0],pts[1],pts[2],pts[3],pts[4],pts[5],pts[6],pts[7],pts[8]);pts=[];}}}"
            + "setMesh(pos,nrm);}"
            + "function parseObj(txt){var vs=[],pos=[],nrm=[],lines=txt.split(/\\r?\\n/);for(var i=0;i<lines.length;i++){var p=lines[i].trim().split(/\\s+/);"
            + "if(p[0]==='v'&&p.length>=4)vs.push([+p[1],+p[2],+p[3]]);else if(p[0]==='f'&&p.length>=4){"
            + "var idxs=[];for(var k=1;k<p.length;k++){var vi=parseInt(p[k].split('/')[0],10);idxs.push(vi>0?vi-1:vs.length+vi);}"
            + "for(var k=1;k<idxs.length-1;k++){var a=vs[idxs[0]],b=vs[idxs[k]],c=vs[idxs[k+1]];if(a&&b&&c)pushTri(pos,nrm,a[0],a[1],a[2],b[0],b[1],b[2],c[0],c[1],c[2]);}}}"
            + "setMesh(pos,nrm);}"
            + "function parseGlb(u8){try{var dv=new DataView(u8.buffer),jl=dv.getUint32(12,true),js=JSON.parse(new TextDecoder().decode(u8.slice(20,20+jl)));"
            + "var bOff=28+jl,bin=u8.buffer,bdv=new DataView(bin,bOff),pos=[],nrm=[];"
            + "function accData(ai){var ac=js.accessors[ai],bv=js.bufferViews[ac.bufferView],off=(bv.byteOffset||0)+(ac.byteOffset||0),cnt=ac.count;"
            + "var comp=ac.componentType,tp=ac.type,num=(tp==='VEC3'?3:(tp==='VEC2'?2:1)),stride=bv.byteStride||(num*(comp===5126?4:(comp===5125?4:2))),out=[];"
            + "for(var i=0;i<cnt;i++){var o=off+i*stride;for(var c=0;c<num;c++){if(comp===5126)out.push(bdv.getFloat32(o+c*4,true));else if(comp===5123)out.push(bdv.getUint16(o+c*2,true));else if(comp===5125)out.push(bdv.getUint32(o+c*4,true));}}return out;}"
            + "(js.meshes||[]).forEach(function(m){(m.primitives||[]).forEach(function(pr){if(pr.attributes.POSITION===undefined)return;"
            + "var vp=accData(pr.attributes.POSITION),idx=pr.indices!==undefined?accData(pr.indices):null;var cnt=idx?idx.length:vp.length/3;"
            + "for(var i=0;i+2<cnt;i+=3){var ia=idx?idx[i]:i,ib=idx?idx[i+1]:i+1,ic=idx?idx[i+2]:i+2;"
            + "pushTri(pos,nrm,vp[ia*3],vp[ia*3+1],vp[ia*3+2],vp[ib*3],vp[ib*3+1],vp[ib*3+2],vp[ic*3],vp[ic*3+1],vp[ic*3+2]);}});});setMesh(pos,nrm);}catch(e){}}"
            + "</script></body></html>";
}
