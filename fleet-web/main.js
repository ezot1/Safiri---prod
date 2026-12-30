import {initializeApp} from "firebase/app";
import {initializeAppCheck, ReCaptchaEnterpriseProvider} from "firebase/app-check";
import {getAuth, onAuthStateChanged, signInWithEmailAndPassword, GoogleAuthProvider,
  signInWithPopup, signOut, setPersistence, browserSessionPersistence} from "firebase/auth";
import {getFunctions, httpsCallable} from "firebase/functions";
import {mount} from "./workspace.js";
import {columns,parseFile,template,matchBank,exportReport} from "./sheets.js";

const el = id => document.getElementById(id);
const form=el("login");
const message=text=>el("authError").textContent=text;
async function boot(){
  const [config,settings] = await Promise.all(["/__/firebase/init.json","/site-config.json"].map(async path=>{
    const response=await fetch(path,{cache:"no-store"});
    if(!response.ok) throw Error("Configuration missing");
    return response.json();
  }));
  if(!settings.siteKey || settings.projectId!==config.projectId) throw Error("Check project settings");
  const app=initializeApp(config);
  initializeAppCheck(app,{provider:new ReCaptchaEnterpriseProvider(settings.siteKey),isTokenAutoRefreshEnabled:true});
  const auth=getAuth(app);
  await setPersistence(auth,browserSessionPersistence);
  const fleet=httpsCallable(getFunctions(app,"us-central1"),"schoolFleet");
  const identity=httpsCallable(getFunctions(app,"us-central1"),"schoolIdentity");
  const platform=location.hash==="#platform";
  if(platform)document.querySelector("#auth h1").textContent="Safiri platform sign-in";
  let dispose;
  onAuthStateChanged(auth,user=>{
    dispose?.();
    form.reset();
    el("auth").hidden=!!user;
    el("shell").hidden=!user;
    if(!user)return;
    dispose=mount(async payload=>{
      if(auth.currentUser?.uid!==user.uid) throw Error("Session changed.");
      try {
        if(platform&&payload.action==="decide")return (await identity(payload)).data;
        const data=(await fleet({...payload,schoolId:user.uid})).data;
        if(platform&&payload.action==="platform")data.review=(await identity({action:"next"})).data;
        return data;
      }
      catch(e){
        if(["functions/permission-denied","functions/unauthenticated"].includes(e.code)){
          message("Check your school approval and sign in again.");
          await signOut(auth);
        }
        throw Error(e.code==="functions/failed-precondition"?e.message:"School service unavailable. Refresh and try again.");
      }
    },{columns,parseFile,template,matchBank,exportReport,platform});
  });
  const toggle=disabled=>{form.querySelector("button").disabled=el("google").disabled=disabled;};
  async function login(action){
    toggle(true);message("");
    try{await action();}
    catch{message("Sign-in failed. Check your account, connection and sign-in method.");}
    finally{toggle(false);}
  }
  form.onsubmit=e=>{
    e.preventDefault();
    login(()=>signInWithEmailAndPassword(auth,form.elements.email.value.trim(),form.elements.password.value));
  };
  el("google").onclick=()=>login(()=>signInWithPopup(auth,new GoogleAuthProvider()));
  el("logout").onclick=()=>signOut(auth);
  message("");toggle(false);
}
boot().catch(()=>message("School sign-in is not configured for this site. Contact your administrator."));
