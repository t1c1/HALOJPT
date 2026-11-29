import { speechPages } from "./pages.js";
const el = id => document.getElementById(id);
const token = location.hash.slice(1) || sessionStorage.getItem("lens.session");
if (token) sessionStorage.setItem("lens.session", token);
history.replaceState(null, "", "/");
let connected = false, signedIn = false, busy = false;
let chatting=false, armToken="", polling=false, generation=0;
let photo = "", turns = [], pages = [], page = -1;
async function api(op, data = {}) {
    const r = await fetch("/api/"+op, {method:"POST", headers:{"Content-Type":"application/json","X-Lens-Session":token || ""},body:JSON.stringify(data)});
    if (r.status === 403) throw new Error("Reopen the private link printed by the launcher.");
    const value = await r.json();
    if (!r.ok) throw new Error(value.error || "Request failed.");
    return value;
}
function controls() {
    for (const id of ["scan","connect","disconnect","camera","file","remove","question","record","ask","describe","translate","reset","lens","next"]) el(id).disabled=busy;
    el("chat").disabled=busy || !connected || !signedIn || chatting;
    el("end-chat").hidden=!chatting;
    el("sample").disabled=busy || !connected;
    el("halo-speak").hidden=!connected || !turns.length;
    el("halo-speak").disabled=busy;
    el("camera").disabled ||= !connected;
    el("record").disabled ||= !connected;
    el("ask").disabled ||= !signedIn;
    for (const id of ["describe","translate"]) el(id).disabled ||= !signedIn || !photo;
    el("disconnect").hidden=!connected;
    el("remove").hidden=!photo;
    el("lens").hidden=!connected || !pages.length;
    el("next").hidden=page<0 || page+1>=pages.length || !connected;
    el("speak").hidden=!turns.length || !window.speechSynthesis;
}
function bind(id, fn) {
    el(id).onclick = async () => {
        if (busy) return;
        busy=true; controls(); el("state").textContent="";
        try { await fn(); } catch(e) { el("state").textContent=e.message; }
        finally { busy=false; controls(); }
    };
}
function setPhoto(value) {
    photo=value; el("preview").hidden=!photo;
    if(photo) el("preview").src="data:image/jpeg;base64,"+photo; else el("preview").removeAttribute("src");
    controls();
}
async function ask(question, active=()=>true) {
    if(!question.trim()) throw new Error("Enter a question first.");
    el("state").textContent="Waiting for an answer…";
    const {answer}=await api("ask",{question,history:turns.slice(-12).map(t=>({question:t.question,answer:t.answer.slice(0,6000)})),photo});
    if(!active())return;
    turns.push({question,answer});
    const article=document.createElement("article"), title=document.createElement("strong"), text=document.createElement("p");
    title.textContent=question; text.textContent=answer; article.append(title,text); el("turns").append(article);
    el("question").value=""; el("state").textContent=""; pages=speechPages(answer); page=-1;
    if(connected) await display(0);
    if(chatting && connected && el("aloud").checked) await speakHalo(answer);
}
async function display(i) {
    if (!pages[i]) return;
    await api("display",{lines:pages[i]}); page=i; el("state").textContent="Lens page "+(i+1)+" of "+pages.length;
}
bind("scan",async()=>{
    el("device").textContent="Scanning…"; const {devices}=await api("scan");
    el("devices").replaceChildren(...devices.map(d=>new Option(d.name,d.id)));
    el("connect").hidden=el("devices").hidden=!devices.length;
    el("device").textContent=devices.length?"Choose your glasses.":"Wake your glasses and release their connection in Noa, then scan again.";
});
bind("connect",async()=>{const r=await api("connect",{id:el("devices").value}); connected=true; el("device").textContent="Connected · "+r.firmware;});
bind("disconnect",async()=>{await endChat();await api("disconnect");connected=false;page=-1;el("device").textContent="Disconnected.";});
bind("camera",async()=>{el("state").textContent="Taking a photo…";setPhoto((await api("photo")).photo);el("state").textContent="Photo ready.";});
el("file").onchange=async()=>{
    const file=el("file").files[0]; if(!file)return;
    busy=true;controls();
    try {
        if(file.type!=="image/jpeg" || file.size>2*1024*1024) throw new Error("Choose a JPEG under 2 MB.");
        const bitmap=await createImageBitmap(file);bitmap.close();
        const reader=new FileReader();
        const url=await new Promise((ok,no)=>{reader.onload=()=>ok(reader.result);reader.onerror=()=>no(new Error("Could not read photo."));reader.readAsDataURL(file);});
        setPhoto(url.split(",")[1]);
    } catch(e){el("state").textContent=e.message;} finally{busy=false;el("file").value="";controls();}
};
bind("remove",()=>setPhoto(""));
bind("record",async()=>{el("state").textContent="Recording eight seconds. Transcribing with the selected engine…";el("question").value=(await api("voice",{engine:el("engine").value})).text;el("state").textContent="Review the transcript and press Ask.";});
bind("ask",()=>ask(el("question").value));
bind("describe",()=>ask("Describe the selected photo."));
bind("translate",()=>ask("Transcribe the visible text in the selected photo and translate it into English."));
bind("lens",()=>display(0));bind("next",()=>display(page+1));
function speakAnswer(){speechSynthesis.cancel();speechSynthesis.speak(new SpeechSynthesisUtterance(turns.at(-1).answer));};
el("speak").onclick=speakAnswer;
bind("reset",async()=>{await endChat();window.speechSynthesis?.cancel();turns=[];pages=[];page=-1;setPhoto("");el("question").value="";el("turns").replaceChildren();if(connected)await api("display",{lines:[]});el("state").textContent="New conversation.";});
controls();
try {
    const s=await api("status");connected=s.connected;signedIn=s.signedIn;el("engine").options[1].disabled=!s.cloudVoice;
    el("account").textContent=signedIn?"Signed in with ChatGPT through Codex on this computer.":"Run codex login, choose Sign in with ChatGPT, then reload.";
    el("voice-help").textContent=s.cloudVoice?"Local transcription downloads a speech model on first use. OpenAI audio transcription uses your separately billed API key.":"Local transcription downloads a speech model on first use. Audio stays on this computer. Press Ask to send the reviewed text.";
} catch(e){el("account").textContent=e.message;} controls();

setInterval(async()=>{
    if(busy || chatting || document.hidden)return;
    try {
        const status=await api("tap-status");
        if(connected!==status.connected){
            connected=status.connected;
            el("device").textContent=connected?"Halo connected.":"Disconnected.";
            controls();
        }
    } catch {}
},3000);

async function arm(activeGeneration) {
    const token=crypto.randomUUID().replaceAll("-","");
    await api("arm",{token});
    if (activeGeneration !== generation) return;
    armToken=token;
    el("chat-state").textContent="Tap once to ask. Each tap sends the transcript and selected photo when ready.";
}
async function endChat() {
    if(!chatting)return;
    chatting=false;generation++;armToken="";
    window.speechSynthesis?.cancel();
    if(connected) await api("disarm").catch(()=>{});
    controls();
    el("chat-state").textContent="Tap conversation ended.";
}
bind("chat",async()=>{
    chatting=true; generation++;
    try {await arm(generation);} catch(error){await endChat();throw error;}
});
el("end-chat").onclick=()=>endChat();
setInterval(async()=>{
    if(!chatting || !armToken || polling || busy)return;
    polling=true;
    const g=generation;
    let captured=false;
    try {
        const status=await api("tap-status");
        if(g!==generation)return;
        if(!status.connected){connected=false;throw new Error("Glasses disconnected.");}
        if(status.tap!==armToken)return;
        if(busy)return;
        captured=true;armToken=""; busy=true;controls();
        window.speechSynthesis?.cancel();
        el("chat-state").textContent="Recording your question…";
        await api("display",{lines:["SPEAK","NOW"]});
        const {text}=await api("voice",{engine:el("engine").value});
        if(g!==generation)return;
        if(!text?.trim()) throw new Error("No speech was recognized.");
        el("question").value=text;
        await ask(text,()=>g===generation);
        if(g===generation)await arm(g);
    }catch(e){await endChat();el("state").textContent=e.message;}
    finally{polling=false;if(captured)busy=false;controls();}
},700);

async function speakHalo(text) {
    // Keep each synthesis request bounded, including long multi-paragraph answers.
    for(const part of text.match(/[\s\S]{1,1500}(?:\s|$)|[\s\S]{1,1500}/g)||[]) {
        const result=await api("speak",{text:part,clarity:el("clarity").checked});
        el("state").textContent="Played on Halo at "+result.volume+"% volume."+
            (result.rejectedBytes===undefined?"":(" Rejected bytes: "+result.rejectedBytes+
            ". Failed PCM bytes: "+result.failedBytes+". Amplifier errors: "+result.ampErrors+"."));
    }
}
bind("sample",()=>speakHalo("Halo speaker check. The next train leaves from platform three."));
bind("halo-speak",()=>speakHalo(turns.at(-1).answer));
