package com.passatb7.callersync;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import org.json.JSONArray;

/**
 * Dark-mode Leaflet OpenStreetMap helper:
 * - Live car position & Parked pin
 * - Speed-coded Green (<55) / Yellow (55-95) / Red (>95 km/h) route polylines + Start/End markers
 * - Interactive Drive Simulation Replay (Play/Pause, Seek, 1x/2x/5x/10x, live telemetry HUD)
 */
public final class MapWebHelper {
    public interface ReplayListener {
        void onReplayState(boolean playing, int idx, int total, float speedKmh, int rpm, long tsMs, double distKm);
        void onSelectTrip(long tripId);
    }

    private MapWebHelper() {}

    @SuppressLint("SetJavaScriptEnabled")
    public static void setup(WebView wv, final ReplayListener listener) {
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        wv.setBackgroundColor(0xFF0A0F18);
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                return true;
            }
        });
        if (listener != null) {
            final Handler main = new Handler(Looper.getMainLooper());
            wv.addJavascriptInterface(new Object() {
                @JavascriptInterface
                public void onState(final boolean playing, final int idx, final int total,
                                    final float speed, final int rpm, final long ts, final double distKm) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            listener.onReplayState(playing, idx, total, speed, rpm, ts, distKm);
                        }
                    });
                }

                @JavascriptInterface
                public void onSelectTrip(final long tripId) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            listener.onSelectTrip(tripId);
                        }
                    });
                }
            }, "AndroidReplay");
        }
        wv.loadDataWithBaseURL("https://unpkg.com/", HTML, "text/html", "utf-8", null);
    }

    public static void updateCar(WebView wv, double lat, double lon, float bearing, boolean parkedValid, double pLat, double pLon) {
        String js = String.format(java.util.Locale.US,
                "if(window.updateCar)updateCar(%f,%f,%f,%b,%f,%f);",
                lat, lon, bearing, parkedValid, pLat, pLon);
        wv.evaluateJavascript(js, null);
    }

    public static void showTripPoints(WebView wv, JSONArray pts) {
        if (pts == null) return;
        wv.evaluateJavascript("if(window.showTrip)showTrip(" + pts.toString() + ");", null);
    }

    public static void showDayTrips(WebView wv, JSONArray dayTrips) {
        if (dayTrips == null) return;
        wv.evaluateJavascript("if(window.showDayTrips)showDayTrips(" + dayTrips.toString() + ");", null);
    }

    public static void clearDayTrips(WebView wv) {
        wv.evaluateJavascript("if(window.clearDayTrips)clearDayTrips();", null);
    }

    public static void togglePlay(WebView wv) {
        wv.evaluateJavascript("if(window.togglePlay)togglePlay();", null);
    }

    public static void pausePlay(WebView wv) {
        wv.evaluateJavascript("if(window.pauseTrip)pauseTrip();", null);
    }

    public static void seekPlay(WebView wv, int idx) {
        wv.evaluateJavascript("if(window.seekTrip)seekTrip(" + idx + ");", null);
    }

    public static void setPlaySpeed(WebView wv, int mult) {
        wv.evaluateJavascript("if(window.setPlaySpeed)setPlaySpeed(" + mult + ");", null);
    }

    public static void showGeofences(WebView wv, JSONArray zones) {
        if (zones == null) return;
        wv.evaluateJavascript("if(window.showGeofences)showGeofences(" + zones.toString() + ");", null);
    }

    public static void centerCar(WebView wv) {
        wv.evaluateJavascript("if(window.centerCar)centerCar();", null);
    }

    private static final String HTML = "<!doctype html><html><head><meta charset='utf-8'>"
            + "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1'>"
            + "<link rel='stylesheet' href='https://unpkg.com/leaflet@1.9.4/dist/leaflet.css' crossorigin='anonymous'/>"
            + "<script src='https://unpkg.com/leaflet@1.9.4/dist/leaflet.js' crossorigin='anonymous'></script>"
            + "<style>html,body,#map{margin:0;padding:0;width:100%;height:100%;background:#0a0f18}"
            + ".leaflet-tile-pane{filter:invert(92%) hue-rotate(180deg) brightness(95%) contrast(90%)}"
            + ".legend{position:fixed;top:8px;right:8px;z-index:999;background:rgba(12,19,32,0.88);"
            + "color:#e2e8f0;padding:4px 8px;border-radius:8px;font:600 10px sans-serif;border:1px solid #334155}"
            + ".tbadge{display:inline-flex;align-items:center;justify-content:center;min-width:22px;height:18px;"
            + "padding:0 4px;border-radius:99px;font:800 10px/16px sans-serif;color:#fff;box-shadow:0 1px 4px rgba(0,0,0,.65);white-space:nowrap}"
            + "</style></head><body>"
            + "<div id='map'></div>"
            + "<div id='leg' class='legend' style='display:none'>"
            + "<span style='color:#22c55e'>● &lt;55</span> &nbsp;"
            + "<span style='color:#facc15'>● 55-95</span> &nbsp;"
            + "<span style='color:#ef4444'>● &gt;95 km/h</span></div>"
            + "<script>"
            + "let map, carMarker, parkMarker, routeGroup, zoneGroup, playMarker, follow=true, lastPos=null;"
            + "let playPts=[], playCumDist=[], playIdx=0, playTimer=null, playSpeed=2, isPlaying=false;"
            + "function esc(s){return String(s==null?'':s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/\"/g,'&quot;').replace(/'/g,'&#39;');}"
            + "function spdColor(s){if(s>=95)return '#ef4444';if(s>=55)return '#facc15';if(s>=4)return '#22c55e';return '#64748b';}"
            + "function haversineKm(a,b){const R=6371,dLat=(b.lat-a.lat)*Math.PI/180,dLon=(b.lon-a.lon)*Math.PI/180;"
            + "const x=Math.sin(dLat/2)**2+Math.cos(a.lat*Math.PI/180)*Math.cos(b.lat*Math.PI/180)*Math.sin(dLon/2)**2;"
            + "return R*2*Math.atan2(Math.sqrt(x),Math.sqrt(1-x));}"
            + "function emitState(){if(!window.AndroidReplay||!playPts.length)return;"
            + "const p=playPts[playIdx]||playPts[0];const d=playCumDist[playIdx]||0;"
            + "window.AndroidReplay.onState(isPlaying,playIdx,playPts.length,p.speed||0,p.rpm||0,p.ts||0,d);}"
            + "function init(){if(typeof L==='undefined'){const m=document.getElementById('map');"
            + "m.innerHTML='<div style=\"color:#94a3b8;padding:24px;font-family:sans-serif\">Offline — tap Retry Map when internet returns<br><button onclick=\"location.reload()\" style=\"margin-top:12px;padding:8px 16px;background:#2563eb;color:#fff;border:0;border-radius:8px\">Retry Map</button></div>';return;}"
            + "map=L.map('map',{zoomControl:true}).setView([45.8,15.9],13);"
            + "L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19}).addTo(map);"
            + "zoneGroup=L.layerGroup().addTo(map);routeGroup=L.layerGroup().addTo(map);"
            + "map.on('dragstart',()=>{follow=false;});}"
            + "window.showGeofences=function(zs){if(!map||!zoneGroup)return;zoneGroup.clearLayers();"
            + "if(!zs)return;for(const z of zs){if(!z.lat&&!z.lon)continue;"
            + "L.circle([z.lat,z.lon],{radius:z.radiusM||180,color:'#a855f7',weight:2,fillColor:'#7c3aed',fillOpacity:0.12}).addTo(zoneGroup).bindPopup('Zone: '+esc(z.name));}};"
            + "window.updateCar=function(lat,lon,bearing,pv,plat,plon){if(!map)return;"
            + "if(lat!==0||lon!==0){lastPos=[lat,lon];if(!carMarker){"
            + "carMarker=L.circleMarker([lat,lon],{radius:8,color:'#fff',weight:3,fillColor:'#2563eb',fillOpacity:1}).addTo(map).bindPopup('VW Passat B7');"
            + "}else{carMarker.setLatLng([lat,lon]);}"
            + "if(follow)map.setView([lat,lon],map.getZoom()<14?15:map.getZoom());}"
            + "if(pv&&(plat!==0||plon!==0)){if(!parkMarker){"
            + "parkMarker=L.circleMarker([plat,plon],{radius:7,color:'#10b981',weight:3,fillColor:'#064e3b',fillOpacity:0.9}).addTo(map).bindPopup('Parked Car');"
            + "}else{parkMarker.setLatLng([plat,plon]);}}};"
            + "window.centerCar=function(){follow=true;if(map&&lastPos)map.setView(lastPos,16);};"
            + "function validCoord(p){return p&&Number.isFinite(p.lat)&&Number.isFinite(p.lon)&&Math.abs(p.lat)<=90&&Math.abs(p.lon)<=180&&(Math.abs(p.lat)>0.0001||Math.abs(p.lon)>0.0001);}"
            + "function cleanPts(raw){const out=[];for(let i=0;i<raw.length;i++){const p=raw[i];if(!validCoord(p))continue;"
            + "if(!out.length){if(raw.length>=3&&validCoord(raw[1])&&validCoord(raw[2])){const dt0=Math.max(0.5,((raw[1].ts||0)-(p.ts||0))/1000);"
            + "const dt1=Math.max(0.5,((raw[2].ts||0)-(raw[1].ts||0))/1000);"
            + "if(haversineKm(p,raw[1])>Math.max(0.35,dt0*0.075)&&haversineKm(raw[1],raw[2])<=Math.max(0.35,dt1*0.075))continue;}out.push(p);continue;}"
            + "const prev=out[out.length-1];const dtS=p.ts&&prev.ts?Math.max(0.5,(p.ts-prev.ts)/1000):2;"
            + "if(haversineKm(prev,p)>Math.max(0.35,dtS*0.075))continue;out.push(p);}return out;}"
            + "window.clearDayTrips=function(){if(!map||!routeGroup)return;pauseTrip();routeGroup.clearLayers();playPts=[];playCumDist=[];"
            + "document.getElementById('leg').style.display='none';follow=true;if(lastPos)map.setView(lastPos,15);};"
            + "function makeBadge(label,bg,ring){return L.divIcon({className:'',iconSize:[24,18],iconAnchor:[12,9],"
            + "html:\"<div class='tbadge' style='background:\"+bg+\";border:2px solid \"+ring+\"'>\"+label+\"</div>\"});}"
            + "window.showDayTrips=function(trips){if(!map||!routeGroup)return;follow=false;pauseTrip();"
            + "routeGroup.clearLayers();playPts=[];playCumDist=[];document.getElementById('leg').style.display='none';"
            + "if(!trips||!trips.length){clearDayTrips();return;}"
            + "const palette=['#38bdf8','#10b981','#f59e0b','#f472b6','#a855f7','#fb7185'];"
            + "const bounds=[];"
            + "for(let i=0;i<trips.length;i++){const tr=trips[i];const num=tr.num||(i+1);"
            + "const col=palette[(num-1)%palette.length];"
            + "const pts=Array.isArray(tr.points)?cleanPts(tr.points):[];"
            + "const sOk=validCoord({lat:tr.startLat,lon:tr.startLon});"
            + "const eOk=validCoord({lat:tr.endLat,lon:tr.endLon});"
            + "let sPt=pts.length?pts[0]:(sOk?{lat:tr.startLat,lon:tr.startLon}:null);"
            + "let ePt=pts.length?pts[pts.length-1]:(eOk?{lat:tr.endLat,lon:tr.endLon}:null);"
            + "if(!sPt&&ePt)sPt=ePt;if(!ePt&&sPt)ePt=sPt;if(!sPt)continue;"
            + "const pop='<b>Trip #'+num+' ('+esc(tr.time||'')+')</b><br>'+(tr.distanceKm||0).toFixed(2)+' km · '+(tr.fuelLiters||0).toFixed(2)+' L · Max '+Math.round(tr.maxSpeed||0)+' km/h'"
            + "+((Number(tr.id)>0&&pts.length>1)?\"<br><a href='#' onclick='if(window.AndroidReplay)AndroidReplay.onSelectTrip(\"+Number(tr.id)+\");return false;' style='color:#38bdf8;font-weight:700'>▶ Replay Route</a>\":'');"
            + "if(pts.length>=2){const ll=[];for(let j=0;j<pts.length;j++){const pt=pts[j];bounds.push([pt.lat,pt.lon]);"
            + "if(j===0||haversineKm(pts[j-1],pt)<=2.5){ll.push([pt.lat,pt.lon]);}else{if(ll.length>1)L.polyline(ll,{color:col,weight:4.5,opacity:0.92}).addTo(routeGroup).bindPopup(pop);ll.length=0;ll.push([pt.lat,pt.lon]);}}"
            + "if(ll.length>1)L.polyline(ll,{color:col,weight:4.5,opacity:0.92}).addTo(routeGroup).bindPopup(pop);"
            + "}else{bounds.push([sPt.lat,sPt.lon]);bounds.push([ePt.lat,ePt.lon]);"
            + "if(sPt!==ePt&&haversineKm(sPt,ePt)>0.01)L.polyline([[sPt.lat,sPt.lon],[ePt.lat,ePt.lon]],{color:col,weight:3,opacity:0.75,dashArray:'6,6'}).addTo(routeGroup).bindPopup(pop);}"
            + "L.marker([sPt.lat,sPt.lon],{icon:makeBadge(num+'A','#16a34a',col),zIndexOffset:200}).addTo(routeGroup).bindPopup(pop);"
            + "L.marker([ePt.lat,ePt.lon],{icon:makeBadge(num+'B','#dc2626',col),zIndexOffset:200}).addTo(routeGroup).bindPopup(pop);}"
            + "if(bounds.length)map.fitBounds(L.latLngBounds(bounds),{padding:[26,26]});else clearDayTrips();};"
            + "window.showTrip=function(pts){if(!map||!pts||!pts.length)return;follow=false;pauseTrip();"
            + "routeGroup.clearLayers();playPts=[];playCumDist=[];"
            + "const valid=cleanPts(pts);if(!valid.length)return;"
            + "playPts=valid;let cum=0;playCumDist.push(0);"
            + "const bounds=[];"
            + "for(let i=0;i<valid.length;i++){const pt=valid[i];bounds.push([pt.lat,pt.lon]);"
            + "if(i>0){const segKm=haversineKm(valid[i-1],pt);cum+=(segKm<=2.5?segKm:0);playCumDist.push(cum);"
            + "if(segKm<=2.5){const avgS=((valid[i-1].speed||0)+(pt.speed||0))*0.5;"
            + "L.polyline([[valid[i-1].lat,valid[i-1].lon],[pt.lat,pt.lon]],{color:spdColor(avgS),weight:5,opacity:0.92}).addTo(routeGroup);}}"
            + "if(pt.evt){const ec=pt.evt==='INCIDENT'?'#dc2626':(pt.evt==='BRAKE'?'#ef4444':(pt.evt==='ACCEL'?'#facc15':(pt.evt==='DPF'?'#fb923c':(pt.evt==='PEAK'?'#38bdf8':'#94a3b8'))));"
            + "L.circleMarker([pt.lat,pt.lon],{radius:pt.evt==='INCIDENT'?8:6,color:'#fff',weight:2,fillColor:ec,fillOpacity:1}).addTo(routeGroup)"
            + ".bindPopup(esc(pt.evt)+' · '+Math.round(pt.speed||0)+' km/h · '+(pt.rpm||0)+' RPM');}}"
            + "L.circleMarker([valid[0].lat,valid[0].lon],{radius:6,color:'#fff',weight:2,fillColor:'#22c55e',fillOpacity:1}).addTo(routeGroup).bindPopup('Start');"
            + "const last=valid[valid.length-1];"
            + "L.circleMarker([last.lat,last.lon],{radius:6,color:'#fff',weight:2,fillColor:'#ef4444',fillOpacity:1}).addTo(routeGroup).bindPopup('Finish');"
            + "playIdx=0;"
            + "playMarker=L.circleMarker([valid[0].lat,valid[0].lon],{radius:9,color:'#fff',weight:3,fillColor:'#38bdf8',fillOpacity:1}).addTo(routeGroup);"
            + "document.getElementById('leg').style.display='block';"
            + "map.fitBounds(L.latLngBounds(bounds),{padding:[24,24]});emitState();};"
            + "function renderPlayFrame(){if(!playPts.length||!playMarker)return;"
            + "const p=playPts[playIdx];playMarker.setLatLng([p.lat,p.lon]);"
            + "playMarker.setStyle({fillColor:spdColor(p.speed||0)});"
            + "if(isPlaying&&map&&!map.getBounds().pad(-0.15).contains([p.lat,p.lon]))map.panTo([p.lat,p.lon]);emitState();}"
            + "window.togglePlay=function(){if(!playPts.length)return;if(isPlaying){pauseTrip();return;}"
            + "if(playIdx>=playPts.length-1)playIdx=0;isPlaying=true;emitState();scheduleNext();};"
            + "function scheduleNext(){clearTimeout(playTimer);if(!isPlaying||!playPts.length)return;"
            + "const delay=Math.max(40,Math.round(350/playSpeed));"
            + "playTimer=setTimeout(()=>{if(!isPlaying)return;if(playIdx<playPts.length-1){playIdx++;renderPlayFrame();scheduleNext();}"
            + "else{isPlaying=false;emitState();}},delay);}"
            + "window.pauseTrip=function(){isPlaying=false;clearTimeout(playTimer);emitState();};"
            + "window.seekTrip=function(idx){if(!playPts.length)return;playIdx=Math.max(0,Math.min(playPts.length-1,idx));renderPlayFrame();};"
            + "window.setPlaySpeed=function(mult){playSpeed=Math.max(1,mult||1);};"
            + "init();</script></body></html>";
}
