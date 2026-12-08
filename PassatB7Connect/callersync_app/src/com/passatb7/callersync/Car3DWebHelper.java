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

    private static final String VIRTUAL_ORIGIN = "https://appassets.passatb7.local/";

    @SuppressLint("SetJavaScriptEnabled")
    public static void init(final WebView wv, final Context ctx) {
        final Context appCtx = ctx.getApplicationContext();
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        wv.setBackgroundColor(Color.parseColor("#070B12"));
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, android.webkit.WebResourceRequest request) {
                try {
                    android.net.Uri u = request != null ? request.getUrl() : null;
                    if (u != null && "appassets.passatb7.local".equals(u.getHost())) {
                        String p = u.getPath();
                        if (p != null && p.startsWith("/car/")) {
                            String name = p.substring(5);
                            if (isSafeAssetName(name)) {
                                return new android.webkit.WebResourceResponse(mimeFor(name), null, appCtx.getAssets().open("car/" + name));
                            }
                        } else if (p != null && p.startsWith("/custom/")) {
                            String name = p.substring(8);
                            if (isSafeAssetName(name)) {
                                File dir = new File(appCtx.getFilesDir(), "car_media");
                                File f = new File(dir, name);
                                if (f.isFile() && f.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator)) {
                                    return new android.webkit.WebResourceResponse(mimeFor(name), null, new FileInputStream(f));
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {}
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                return true;
            }

            @Override public void onPageFinished(WebView view, String url) {
                pushSavedMedia(view, appCtx);
            }
        });
        wv.loadDataWithBaseURL(VIRTUAL_ORIGIN, HTML, "text/html", "utf-8", null);
    }

    private static boolean isSafeAssetName(String name) {
        return name != null && !name.isEmpty() && !name.contains("..") && !name.contains("/") && !name.contains("\\");
    }

    private static String mimeFor(String name) {
        String lo = name.toLowerCase(Locale.US);
        if (lo.endsWith(".png")) return "image/png";
        if (lo.endsWith(".jpg") || lo.endsWith(".jpeg")) return "image/jpeg";
        if (lo.endsWith(".webp")) return "image/webp";
        return "application/octet-stream";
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

        boolean loadedCustom = false;
        File[] fs = dir.exists() ? dir.listFiles() : null;
        if (fs != null) {
            for (File f : fs) {
                String n = f.getName().toLowerCase(Locale.US);
                if (n.startsWith("custom_model.") && (n.endsWith(".glb") || n.endsWith(".obj") || n.endsWith(".stl"))) {
                    loadModelFileIntoWebView(wv, f);
                    loadedCustom = true;
                    break;
                }
            }
        }
        if (!loadedCustom) {
            loadAssetGlbIntoWebView(wv, ctx, "car/passat_b7.glb");
        }
    }

    private static void loadAssetGlbIntoWebView(final WebView wv, final Context ctx, final String assetPath) {
        if (wv == null || ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override public void run() {
                try (java.io.InputStream is = appCtx.getAssets().open(assetPath)) {
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                    byte[] all = bos.toByteArray();
                    if (all.length > 0 && all.length <= 16 * 1024 * 1024) {
                        final String js = "if(window.loadModelB64)loadModelB64('glb'," + q(Base64.encodeToString(all, Base64.NO_WRAP)) + ");";
                        wv.post(new Runnable() {
                            @Override public void run() { wv.evaluateJavascript(js, null); }
                        });
                    }
                } catch (Throwable ignored) {}
            }
        }, "Pb7Load3D").start();
    }

    public static void loadModelFileIntoWebView(final WebView wv, final File f) {
        if (wv == null || f == null || !f.isFile() || f.length() > 16 * 1024 * 1024L) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    byte[] buf = new byte[(int) f.length()];
                    try (FileInputStream fis = new FileInputStream(f)) {
                        int off = 0, n;
                        while (off < buf.length && (n = fis.read(buf, off, buf.length - off)) > 0) off += n;
                    }
                    String b64 = Base64.encodeToString(buf, Base64.NO_WRAP);
                    String name = f.getName().toLowerCase(Locale.US);
                    String ext = name.endsWith(".glb") ? "glb" : (name.endsWith(".obj") ? "obj" : "stl");
                    final String js = "if(window.loadModelB64)loadModelB64(" + q(ext) + "," + q(b64) + ");";
                    wv.post(new Runnable() {
                        @Override public void run() { wv.evaluateJavascript(js, null); }
                    });
                } catch (Throwable ignored) {}
            }
        }, "Pb7LoadCustom3D").start();
    }

    public static void setDoorsState(WebView wv, boolean anyOpen) {
        if (wv == null) return;
        wv.evaluateJavascript("if(window.setDoorsOpen)setDoorsOpen(" + (anyOpen ? "true" : "false") + ");", null);
    }

    private static String uriOrAsset(File dir, String customName, String assetName) {
        File f = new File(dir, customName);
        if (f.isFile() && f.length() > 200) return VIRTUAL_ORIGIN + "custom/" + customName + "?t=" + f.lastModified();
        return VIRTUAL_ORIGIN + "car/" + assetName;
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
            + "var ANGLES=['side','front','rear','top']; var curAngle='side', doorsOpen=false, doorTarget=0, doorCur=0, spinning=false, meshMode=false, hasMesh=false;"
            + "var rotY=0.65, rotX=0.28, zoom=1.0, flip=1, drag=false, lx=0, ly=0;"
            + "function setCarImages(f,r,s,t,to){IMGS.front=f;IMGS.rear=r;IMGS.side=s;IMGS.top=t;IMGS.top_open=to;applyPhoto();}"
            + "function setDoorsOpen(o){doorsOpen=!!o;doorTarget=doorsOpen?0.92:0;bDoors.textContent=doorsOpen?'Doors: Open':'Doors: Closed';"
            + "bDoors.className=doorsOpen?'on':'';if(!meshMode){if(doorsOpen)setAngle('top');else applyPhoto();}}"
            + "function toggleDoors(){setDoorsOpen(!doorsOpen);}"
            + "function setAngle(a){curAngle=a;if(meshMode){"
            + "if(a==='side'){rotY=0.0;rotX=0.08;}else if(a==='front'){rotY=-1.57;rotX=0.14;}else if(a==='rear'){rotY=1.57;rotX=0.14;}else if(a==='top'){rotY=0.0;rotX=1.35;}"
            + "return;}meshMode=false;gl.style.display='none';photoWrap.style.display='flex';"
            + "['bSide','bFront','bRear','bTop'].forEach(function(id){document.getElementById(id).className='';});"
            + "document.getElementById('b'+a.charAt(0).toUpperCase()+a.slice(1)).className='on';"
            + "if(a!=='side')flip=1; applyPhoto();}"
            + "function applyPhoto(){var key=(curAngle==='top'&&doorsOpen)?'top_open':curAngle;carImg.src=IMGS[key]||IMGS.side;"
            + "carImg.style.transform='scaleX('+flip+') scale('+zoom.toFixed(2)+') rotateY('+(Math.sin(rotY)*18).toFixed(1)+'deg)';"
            + "badge.textContent=curAngle.toUpperCase()+(doorsOpen&&curAngle==='top'?' · DOORS OPEN':'')+' · PASSAT B7';}"
            + "function toggleSpin(){spinning=!spinning;bSpin.className=spinning?'on':'';}"
            + "function toggleMode(){if(!hasMesh)return;meshMode=!meshMode;gl.style.display=meshMode?'block':'none';photoWrap.style.display=meshMode?'none':'flex';"
            + "bMesh.className=meshMode?'on':'';badge.textContent=meshMode?'VW PASSAT B7 3D MODEL':'360° PASSAT B7 STUDIO';}"
            + "setInterval(function(){if(!spinning||meshMode)return;var idx=(ANGLES.indexOf(curAngle)+1)%ANGLES.length;setAngle(ANGLES[idx]);},1800);"
            + "stage.addEventListener('pointerdown',function(e){drag=true;lx=e.clientX;ly=e.clientY;});"
            + "window.addEventListener('pointerup',function(){drag=false;});"
            + "stage.addEventListener('pointermove',function(e){if(!drag)return;var dx=e.clientX-lx,dy=e.clientY-ly;lx=e.clientX;ly=e.clientY;"
            + "if(meshMode){rotY+=dx*0.012;rotX=Math.max(-1.45,Math.min(1.45,rotX+dy*0.01));}else{rotY+=dx*0.02;if(Math.abs(dx)>28){var i=ANGLES.indexOf(curAngle);setAngle(ANGLES[(i+(dx>0?1:3))%4]);lx=e.clientX;}applyPhoto();}});"
            + "stage.addEventListener('wheel',function(e){e.preventDefault();zoom=Math.max(0.45,Math.min(2.6,zoom-(e.deltaY>0?0.1:-0.1)));if(!meshMode)applyPhoto();},{passive:false});"
            // Embedded multi-material WebGL 3D Engine (glTF 2.0 Nodes + PBR Colors + Animated Doors + Glass Blend)
            + "var glCtx=null,prog=null,glbParts=[],simpleBuf=null,animStarted=false,glbTex=null,hasGlbTex=false;"
            + "function initGl(){if(glCtx)return glCtx;glCtx=gl.getContext('webgl')||gl.getContext('experimental-webgl');if(!glCtx)return null;"
            + "var vs='attribute vec3 p;attribute vec3 n;attribute vec2 uv;uniform mat4 mvp;uniform mat4 mv;varying vec3 vN;varying vec3 vP;varying vec2 vUv;void main(){vN=mat3(mv)*n;vP=vec3(mv*vec4(p,1.0));vUv=uv;gl_Position=mvp*vec4(p,1.0);}';"
            + "var fs='precision mediump float;varying vec3 vN;varying vec3 vP;varying vec2 vUv;uniform vec4 uCol;uniform vec3 uEm;uniform sampler2D uTex;uniform float uUseTex;void main(){"
            + "vec3 N=normalize(vN);if(!gl_FrontFacing)N=-N;vec3 V=normalize(-vP);"
            + "vec3 L1=normalize(vec3(0.45,0.85,0.55)),L2=normalize(vec3(-0.6,0.35,-0.5));"
            + "float d1=max(dot(N,L1),0.0),d2=max(dot(N,L2),0.0)*0.45;"
            + "vec3 H=normalize(L1+V);float sp=pow(max(dot(N,H),0.0),32.0)*(uUseTex>0.5?0.22:0.65);"
            + "float fres=pow(1.0-max(dot(N,V),0.0),2.4)*0.24;"
            + "vec4 base=uUseTex>0.5?texture2D(uTex,vUv)*uCol:uCol;"
            + "float amb=uUseTex>0.5?0.70:0.42;float diff=uUseTex>0.5?0.42:0.88;"
            + "vec3 c=base.rgb*(amb+diff*d1+d2)+vec3(sp)+vec3(0.32,0.58,0.92)*fres+uEm*0.85;"
            + "gl_FragColor=vec4(clamp(c,0.0,1.0),base.a);}';"
            + "function sh(t,s){var o=glCtx.createShader(t);glCtx.shaderSource(o,s);glCtx.compileShader(o);return o;}"
            + "prog=glCtx.createProgram();glCtx.attachShader(prog,sh(glCtx.VERTEX_SHADER,vs));glCtx.attachShader(prog,sh(glCtx.FRAGMENT_SHADER,fs));glCtx.linkProgram(prog);glCtx.useProgram(prog);"
            + "glCtx.enable(glCtx.DEPTH_TEST);glCtx.enable(glCtx.BLEND);glCtx.blendFunc(glCtx.SRC_ALPHA,glCtx.ONE_MINUS_SRC_ALPHA);"
            + "if(!animStarted){animStarted=true;requestAnimationFrame(drawGl);}return glCtx;}"
            + "function m4Mul(a,b){var o=new Float32Array(16);for(var c=0;c<4;c++)for(var r=0;r<4;r++)o[c*4+r]=a[r]*b[c*4]+a[4+r]*b[c*4+1]+a[8+r]*b[c*4+2]+a[12+r]*b[c*4+3];return o;}"
            + "function m4Persp(fovy,asp,zn,zf){var f=1/Math.tan(fovy/2),nf=1/(zn-zf);return new Float32Array([f/asp,0,0,0, 0,f,0,0, 0,0,(zf+zn)*nf,-1, 0,0,2*zf*zn*nf,0]);}"
            + "function m4RotX(a){var c=Math.cos(a),s=Math.sin(a);return new Float32Array([1,0,0,0, 0,c,s,0, 0,-s,c,0, 0,0,0,1]);}"
            + "function m4RotY(a){var c=Math.cos(a),s=Math.sin(a);return new Float32Array([c,0,-s,0, 0,1,0,0, s,0,c,0, 0,0,0,1]);}"
            + "function m4Tr(x,y,z){return new Float32Array([1,0,0,0, 0,1,0,0, 0,0,1,0, x,y,z,1]);}"
            + "function drawGl(){requestAnimationFrame(drawGl);if(!glCtx||!meshMode)return;"
            + "if(spinning)rotY+=0.012;"
            + "if(Math.abs(doorCur-doorTarget)>0.002)doorCur+=(doorTarget-doorCur)*0.15;"
            + "var w=gl.clientWidth,h=gl.clientHeight;if(gl.width!==w||gl.height!==h){gl.width=w;gl.height=h;glCtx.viewport(0,0,w,h);}"
            + "glCtx.clearColor(0.03,0.05,0.09,1);glCtx.clear(glCtx.COLOR_BUFFER_BIT|glCtx.DEPTH_BUFFER_BIT);"
            + "var P=m4Persp(0.68,w/Math.max(1,h),0.2,30.0);"
            + "var V=m4Mul(m4Tr(0,-0.08,-5.3/Math.max(0.45,zoom)),m4Mul(m4RotX(rotX),m4RotY(rotY)));"
            + "var lp=glCtx.getAttribLocation(prog,'p'),ln=glCtx.getAttribLocation(prog,'n'),lu=glCtx.getAttribLocation(prog,'uv');"
            + "var uMvp=glCtx.getUniformLocation(prog,'mvp'),uMv=glCtx.getUniformLocation(prog,'mv'),uCol=glCtx.getUniformLocation(prog,'uCol'),uEm=glCtx.getUniformLocation(prog,'uEm'),uTex=glCtx.getUniformLocation(prog,'uTex'),uUse=glCtx.getUniformLocation(prog,'uUseTex');"
            + "if(hasGlbTex&&glbTex){glCtx.activeTexture(glCtx.TEXTURE0);glCtx.bindTexture(glCtx.TEXTURE_2D,glbTex);glCtx.uniform1i(uTex,0);}"
            + "function renderPass(blendPass){glCtx.depthMask(!blendPass);for(var i=0;i<glbParts.length;i++){var pt=glbParts[i];if(!!pt.blend!==blendPass)continue;"
            + "var da=0;if(pt.node==='Door_FL')da=doorCur;else if(pt.node==='Door_FR')da=-doorCur;else if(pt.node==='Door_RL')da=doorCur*0.92;else if(pt.node==='Door_RR')da=-doorCur*0.92;"
            + "var M=m4Tr(pt.tx,pt.ty-0.58,pt.tz);if(da!==0)M=m4Mul(M,m4RotY(da));var MV=m4Mul(V,M),MVP=m4Mul(P,MV);"
            + "glCtx.uniformMatrix4fv(uMvp,false,MVP);glCtx.uniformMatrix4fv(uMv,false,MV);"
            + "glCtx.uniform4fv(uCol,pt.col);glCtx.uniform3fv(uEm,pt.em);glCtx.uniform1f(uUse,(pt.uvb&&hasGlbTex)?1.0:0.0);"
            + "glCtx.bindBuffer(glCtx.ARRAY_BUFFER,pt.vb);glCtx.enableVertexAttribArray(lp);glCtx.vertexAttribPointer(lp,3,glCtx.FLOAT,false,0,0);"
            + "glCtx.bindBuffer(glCtx.ARRAY_BUFFER,pt.nb);glCtx.enableVertexAttribArray(ln);glCtx.vertexAttribPointer(ln,3,glCtx.FLOAT,false,0,0);"
            + "if(pt.uvb&&lu>=0){glCtx.bindBuffer(glCtx.ARRAY_BUFFER,pt.uvb);glCtx.enableVertexAttribArray(lu);glCtx.vertexAttribPointer(lu,2,glCtx.FLOAT,false,0,0);}else if(lu>=0){glCtx.disableVertexAttribArray(lu);}"
            + "if(pt.ib){glCtx.bindBuffer(glCtx.ELEMENT_ARRAY_BUFFER,pt.ib);glCtx.drawElements(glCtx.TRIANGLES,pt.cnt,glCtx.UNSIGNED_SHORT,0);}"
            + "else{glCtx.drawArrays(glCtx.TRIANGLES,0,pt.cnt);}}}"
            + "renderPass(false);renderPass(true);glCtx.depthMask(true);}"
            + "function setMesh(pos,norm){if(!pos||pos.length<9)return;initGl();"
            + "var mn=[1e9,1e9,1e9],mx=[-1e9,-1e9,-1e9];for(var i=0;i<pos.length;i++){var a=i%3;if(pos[i]<mn[a])mn[a]=pos[i];if(pos[i]>mx[a])mx[a]=pos[i];}"
            + "var cx=(mn[0]+mx[0])/2,cy=(mn[1]+mx[1])/2,cz=(mn[2]+mx[2])/2,sp=Math.max(mx[0]-mn[0],mx[1]-mn[1],mx[2]-mn[2])||1,sc=4.2/sp;"
            + "for(var i=0;i<pos.length;i+=3){pos[i]=(pos[i]-cx)*sc;pos[i+1]=(pos[i+1]-cy)*sc+0.58;pos[i+2]=(pos[i+2]-cz)*sc;}"
            + "var vb=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ARRAY_BUFFER,vb);glCtx.bufferData(glCtx.ARRAY_BUFFER,new Float32Array(pos),glCtx.STATIC_DRAW);"
            + "var nb=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ARRAY_BUFFER,nb);glCtx.bufferData(glCtx.ARRAY_BUFFER,new Float32Array(norm),glCtx.STATIC_DRAW);"
            + "glbParts=[{node:'Root',tx:0,ty:0,tz:0,col:[0.22,0.52,0.92,1],em:[0,0,0],blend:false,vb:vb,nb:nb,cnt:pos.length/3}];"
            + "showMeshReady(pos.length/9|0);}"
            + "function showMeshReady(tris){hasMesh=true;bMesh.style.display='inline-block';bMesh.textContent='3D Model';meshMode=true;spinning=true;bSpin.className='on';gl.style.display='block';photoWrap.style.display='none';"
            + "bMesh.className='on';badge.textContent='VW PASSAT B7 3D MODEL';}"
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
            + "function parseGlb(u8){try{initGl();var dv=new DataView(u8.buffer),jl=dv.getUint32(12,true),js=JSON.parse(new TextDecoder().decode(u8.slice(20,20+jl)));"
            + "var bOff=28+jl,bin=u8.buffer,bdv=new DataView(bin,bOff);glbParts=[];hasGlbTex=false;var totalTris=0;"
            + "if(js.images&&js.images.length&&js.images[0].bufferView!==undefined){var ibv=js.bufferViews[js.images[0].bufferView],io=bOff+(ibv.byteOffset||0);"
            + "var blob=new Blob([u8.slice(io,io+ibv.byteLength)],{type:js.images[0].mimeType||'image/png'}),tImg=new Image();"
            + "tImg.onload=function(){if(!glCtx)return;if(!glbTex)glbTex=glCtx.createTexture();glCtx.bindTexture(glCtx.TEXTURE_2D,glbTex);"
            + "glCtx.texParameteri(glCtx.TEXTURE_2D,glCtx.TEXTURE_WRAP_S,glCtx.CLAMP_TO_EDGE);glCtx.texParameteri(glCtx.TEXTURE_2D,glCtx.TEXTURE_WRAP_T,glCtx.CLAMP_TO_EDGE);"
            + "glCtx.texParameteri(glCtx.TEXTURE_2D,glCtx.TEXTURE_MIN_FILTER,glCtx.LINEAR);glCtx.texParameteri(glCtx.TEXTURE_2D,glCtx.TEXTURE_MAG_FILTER,glCtx.LINEAR);"
            + "glCtx.texImage2D(glCtx.TEXTURE_2D,0,glCtx.RGBA,glCtx.RGBA,glCtx.UNSIGNED_BYTE,tImg);hasGlbTex=true;URL.revokeObjectURL(tImg.src);};"
            + "tImg.src=URL.createObjectURL(blob);}"
            + "function accView(ai){var ac=js.accessors[ai],bv=js.bufferViews[ac.bufferView],off=bOff+(bv.byteOffset||0)+(ac.byteOffset||0),cnt=ac.count,"
            + "tp=ac.type,num=(tp==='VEC3'?3:(tp==='VEC2'?2:1)),ct=ac.componentType;"
            + "if(!bv.byteStride){if(ct===5126&&(off%4===0))return new Float32Array(bin,off,cnt*num);"
            + "if(ct===5123&&(off%2===0))return new Uint16Array(bin,off,cnt*num);}"
            + "var out=ct===5123?new Uint16Array(cnt*num):(ct===5125?new Uint32Array(cnt*num):new Float32Array(cnt*num)),st=bv.byteStride||(num*(ct===5123?2:4)),rel=(bv.byteOffset||0)+(ac.byteOffset||0);"
            + "for(var i=0;i<cnt;i++){var o=rel+i*st;for(var c=0;c<num;c++)out[i*num+c]=(ct===5126?bdv.getFloat32(o+c*4,true):(ct===5123?bdv.getUint16(o+c*2,true):bdv.getUint32(o+c*4,true)));}return out;}"
            + "var nodes=js.nodes||[];if(!nodes.length&&js.meshes)nodes=js.meshes.map(function(_,i){return{name:'M'+i,mesh:i};});"
            + "nodes.forEach(function(nd){if(nd.mesh===undefined)return;var m=js.meshes[nd.mesh];var tr=nd.translation||[0,0,0];"
            + "(m.primitives||[]).forEach(function(pr){if(pr.attributes.POSITION===undefined)return;"
            + "var mat=pr.material!==undefined&&js.materials?js.materials[pr.material]:null;"
            + "var col=(mat&&mat.pbrMetallicRoughness&&mat.pbrMetallicRoughness.baseColorFactor)?mat.pbrMetallicRoughness.baseColorFactor:[1,1,1,1];"
            + "var em=(mat&&mat.emissiveFactor)?mat.emissiveFactor:[0,0,0];var bl=mat&&mat.alphaMode==='BLEND';"
            + "var vp=accView(pr.attributes.POSITION),vn=pr.attributes.NORMAL!==undefined?accView(pr.attributes.NORMAL):null,vu=pr.attributes.TEXCOORD_0!==undefined?accView(pr.attributes.TEXCOORD_0):null,idx=pr.indices!==undefined?accView(pr.indices):null;"
            + "if(vn&&idx&&(idx instanceof Uint16Array)){var vb=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ARRAY_BUFFER,vb);glCtx.bufferData(glCtx.ARRAY_BUFFER,vp,glCtx.STATIC_DRAW);"
            + "var nb=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ARRAY_BUFFER,nb);glCtx.bufferData(glCtx.ARRAY_BUFFER,vn,glCtx.STATIC_DRAW);"
            + "var uvb=null;if(vu){uvb=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ARRAY_BUFFER,uvb);glCtx.bufferData(glCtx.ARRAY_BUFFER,vu,glCtx.STATIC_DRAW);}"
            + "var ib=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ELEMENT_ARRAY_BUFFER,ib);glCtx.bufferData(glCtx.ELEMENT_ARRAY_BUFFER,idx,glCtx.STATIC_DRAW);"
            + "totalTris+=(idx.length/3|0);glbParts.push({node:nd.name||'',tx:tr[0],ty:tr[1],tz:tr[2],col:col,em:em,blend:!!bl,vb:vb,nb:nb,uvb:uvb,ib:ib,cnt:idx.length});return;}"
            + "var pos=[],nrm=[],cnt=idx?idx.length:vp.length/3;"
            + "for(var i=0;i+2<cnt;i+=3){var ia=idx?idx[i]:i,ib=idx?idx[i+1]:i+1,ic=idx?idx[i+2]:i+2;"
            + "if(vn){pos.push(vp[ia*3],vp[ia*3+1],vp[ia*3+2],vp[ib*3],vp[ib*3+1],vp[ib*3+2],vp[ic*3],vp[ic*3+1],vp[ic*3+2]);"
            + "nrm.push(vn[ia*3],vn[ia*3+1],vn[ia*3+2],vn[ib*3],vn[ib*3+1],vn[ib*3+2],vn[ic*3],vn[ic*3+1],vn[ic*3+2]);}"
            + "else{pushTri(pos,nrm,vp[ia*3],vp[ia*3+1],vp[ia*3+2],vp[ib*3],vp[ib*3+1],vp[ib*3+2],vp[ic*3],vp[ic*3+1],vp[ic*3+2]);}}"
            + "var vb=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ARRAY_BUFFER,vb);glCtx.bufferData(glCtx.ARRAY_BUFFER,new Float32Array(pos),glCtx.STATIC_DRAW);"
            + "var nb=glCtx.createBuffer();glCtx.bindBuffer(glCtx.ARRAY_BUFFER,nb);glCtx.bufferData(glCtx.ARRAY_BUFFER,new Float32Array(nrm),glCtx.STATIC_DRAW);"
            + "totalTris+=(pos.length/9|0);glbParts.push({node:nd.name||'',tx:tr[0],ty:tr[1],tz:tr[2],col:col,em:em,blend:!!bl,vb:vb,nb:nb,uvb:null,ib:null,cnt:pos.length/3});});});"
            + "if(glbParts.length)showMeshReady(totalTris);}catch(e){}}"
            + "</script></body></html>";
}
