// ===================== Client web Smart Healthcare =====================
// Une seule page. Le MENU et les écrans dépendent du RÔLE (patient / médecin / admin).
// Toutes les données viennent de la Gateway (API) avec le token JWT.

const S = { lang: localStorage.getItem("lang") || "fr", token: null, user: null, timers: [], map: null, urgence: null, fired: {} };
const $ = id => document.getElementById(id);
const t = k => I18N[S.lang][k] ?? I18N.fr[k] ?? k;
// Échappe le HTML : évite l'injection de code (XSS) dans les données affichées
const esc = s => String(s ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
const view = html => { $("view").innerHTML = html; };
const label = (prefix, v) => I18N[S.lang][prefix + v] ?? v;          // ex. label("t_", "CHUTE") -> "Chute détectée"
const badge = r => `<span class="badge ${esc(r)}">${esc(label("r_", r))}</span>`;
const num = (v, d = 0) => Number(v).toFixed(d);

// ---------- Appel de la Gateway ----------
async function api(path, method = "GET", body) {
  const r = await fetch(API + path, {
    method,
    headers: { "Content-Type": "application/json", ...(S.token ? { Authorization: "Bearer " + S.token } : {}) },
    body: body ? JSON.stringify(body) : undefined
  });
  if (r.status === 401 && S.token) { logout(); throw new Error("401"); }
  if (!r.ok) { let m = r.status; try { m = (await r.json()).message || m; } catch (e) {} throw new Error(m); }
  return r.json();
}
// Requête GraphQL : un seul endpoint, le client choisit les champs
async function gql(query, variables) {
  const r = await api("/graphql", "POST", { query, variables });
  if (r.errors) throw new Error(r.errors[0].message);
  return r.data;
}
const toast = txt => {
  const d = document.createElement("div"); d.className = "toast"; d.textContent = txt;
  $("toasts").appendChild(d); setTimeout(() => d.remove(), 8000);
};
const safe = fn => async (...a) => { try { await fn(...a); } catch (e) { if (e.message !== "401") toast(t("error") + " : " + e.message); } };

// ---------- Langue ----------
function setLang(l) {
  S.lang = l; localStorage.setItem("lang", l);
  document.documentElement.lang = l; document.documentElement.dir = l === "ar" ? "rtl" : "ltr";
}
function langSelect() {
  return `<select onchange="setLang(this.value);S.user?shell(S.page):loginView()">
    ${[["fr", "Français"], ["en", "English"], ["ar", "العربية"]].map(([k, n]) => `<option value="${k}" ${S.lang === k ? "selected" : ""}>${n}</option>`).join("")}</select>`;
}

// ---------- Connexion ----------
function loginView() {
  setLang(S.lang);
  $("app").innerHTML = `<div class="auth">
    <section class="hero"><div class="hero-in"><h1>${t("appName")}</h1><p>${t("tagline")}</p></div></section>
    <section class="formside"><div class="formbox">
      <div class="lang">${langSelect()}</div>
      <h2>${t("welcome")}</h2><p class="mut">${t("loginSub")}</p>
      <label>${t("username")}</label><input id="u" autocomplete="username" autofocus>
      <label>${t("password")}</label>
      <div class="pw"><input id="p" type="password" autocomplete="current-password"><button type="button" class="eye" id="eye">${t("showPwd")}</button></div>
      <button id="go" class="big">${t("login")}</button>
      <div class="demo"><b>${t("demoTitle")}</b>
        <button type="button" onclick="fill('patient1','patient')">${t("role_patient")}</button>
        <button type="button" onclick="fill('dr.ben','doctor')">${t("role_doctor")}</button>
        <button type="button" onclick="fill('admin','admin')">${t("role_admin")}</button></div>
    </div></section></div>`;
  const go = async () => {
    try {
      S.user = await api("/auth/login", "POST", { username: $("u").value.trim(), password: $("p").value.trim() });
      S.token = S.user.token; shell();
    } catch (e) {
      console.error("Login :", e);
      toast(e.message === "401" ? t("loginError") : t("gatewayDown"));   // 401 = mauvais identifiants, sinon Gateway injoignable
    }
  };
  $("go").onclick = go;
  $("p").onkeydown = e => { if (e.key === "Enter") go(); };
  $("eye").onclick = () => { $("p").type = $("p").type === "password" ? "text" : "password"; };
}
window.fill = (u, p) => { $("u").value = u; $("p").value = p; $("p").focus(); };
function logout() { S.token = null; S.user = null; location.reload(); }

// ---------- Menus par rôle ----------
const MENUS = {
  patient: ["home", "rdv", "ordonnances", "assurance", "sante", "assistant", "urgence", "rappels", "profil"],
  doctor: ["dashboard", "surveillance", "interventions", "actes"],
  admin: ["services", "interventions", "ressources"]
};
function shell(page) {
  setLang(S.lang);
  page = page || MENUS[S.user.role][0];
  S.page = page;
  const ini = S.user.nom.split(" ").map(w => w[0]).slice(0, 2).join("").toUpperCase();
  $("app").innerHTML = `<div class="layout">
    <aside class="side"><div class="brand">${t("appName")}</div>
      <nav>${MENUS[S.user.role].map(k => `<button class="${k === page ? "on" : ""}" onclick="go('${k}')">${t(k)}</button>`).join("")}</nav>
      <div class="side-foot">${langSelect()}<button class="out" onclick="logout()">${t("logout")}</button></div></aside>
    <div class="content">
      <div class="topbar"><h1>${t(page)}</h1>
        <div class="user"><div class="avatar">${esc(ini)}</div><div><b>${esc(S.user.nom)}</b><small>${t("role_" + S.user.role)}</small></div></div></div>
      <main id="view"></main></div></div>`;
  S.timers.forEach(clearInterval); S.timers = [];
  if (S.map) { S.map.remove(); S.map = null; }
  safe(VIEWS[page])();
  if (S.user.role === "patient" && !S.remStarted) startReminders();
}
const go = shell;

// ===================== ECRANS =====================
const VIEWS = {

  // ---------- PATIENT : accueil (capteur gRPC en temps réel + alerte) ----------
  async home() {
    view(`<div class="card"><h3>${t("sensor")}</h3><div id="sensor"></div>
      <p><button class="gray" id="demo">${t("demoCrise")}</button></p></div><div id="banner"></div>`);
    const pid = S.user.patientId;
    const refresh = safe(async () => {
      const c = await api("/orchestrateur/capteur/" + pid);
      $("sensor").innerHTML = `<div class="tiles">
        <div class="tile ${c.connecte ? "ok" : "ko"}"><small>${t("sensor")}</small><b>${c.connecte ? t("connected") : t("disconnected")}</b></div>
        <div class="tile"><small>${t("hr")}</small><b>${c.frequenceCardiaque}<em>bpm</em></b></div>
        <div class="tile"><small>SpO2</small><b>${c.spo2}<em>%</em></b></div>
        <div class="tile"><small>${t("temp")}</small><b>${num(c.temperature, 1)}<em>°C</em></b></div></div>`;
      const iv = c.derniereIntervention;
      if (iv && Date.now() - iv.timestamp < 10 * 60 * 1000) {
        S.urgence = iv.urgenceId;
        $("banner").innerHTML = `<div class="card alert"><h3>${t("alertBanner")}</h3>
          <p><b>${esc(label("t_", iv.type))}</b> : ${esc(iv.valeur)}</p>
          <ul class="steps">${iv.steps.map(s => `<li>${esc(s)}</li>`).join("")}</ul>
          <button onclick="go('urgence')">${t("trackAmbulance")}</button></div>`;
      }
    });
    $("demo").onclick = safe(() => api("/orchestrateur/simuler-crise/" + pid, "POST"));
    refresh(); S.timers.push(setInterval(refresh, 3000));
  },

  // ---------- PATIENT : rendez-vous (REST, CRUD) ----------
  async rdv() {
    const [slots, mine] = await Promise.all([api("/rest/slots"), api("/rest/appointments?patientId=" + S.user.patientId)]);
    const specs = [...new Set(slots.map(s => s.specialite))];
    view(`<div class="card"><h3>${t("free")}</h3>
      <div class="row"><label>${t("specialty")}</label><select id="spec"><option value="">${t("all")}</option>${specs.map(s => `<option>${s}</option>`).join("")}</select></div>
      <table id="slots"></table></div>
      <div class="card"><h3>${t("mine")}</h3><table>${mine.map(a => `<tr><td>${esc(a.medecin)}</td><td>${esc(a.specialite)}</td><td>${esc(a.date)}</td><td>
        <select id="mv${a.id}">${slots.filter(s => s.specialite === a.specialite).slice(0, 10).map(s => `<option value="${s.id}">${esc(s.date)}</option>`).join("")}</select>
        <button class="gray" onclick="moveApp(${a.id})">${t("move")}</button>
        <button class="red" onclick="cancelApp(${a.id})">${t("cancel")}</button></td></tr>`).join("") || `<tr><td>${t("none")}</td></tr>`}</table></div>`);
    const draw = () => {
      const f = $("spec").value;
      $("slots").innerHTML = slots.filter(s => !f || s.specialite === f).slice(0, 15).map(s =>
        `<tr><td>${esc(s.medecin)}</td><td>${esc(s.specialite)}</td><td>${esc(s.date)}</td><td><button onclick="bookSlot(${s.id})">${t("book")}</button></td></tr>`).join("");
    };
    $("spec").onchange = draw; draw();
  },

  // ---------- PATIENT : ordonnances ----------
  async ordonnances() {
    const p = await api("/rest/prescriptions?patientId=" + S.user.patientId);
    view(`<div class="card"><table><tr><th>${t("date")}</th><th>${t("doctor")}</th><th>${t("drug")}</th><th>${t("posology")}</th><th>${t("hours")}</th></tr>
      ${p.map(x => `<tr><td>${esc(x.date)}</td><td>${esc(x.medecin)}</td><td>${esc(x.medicament)}</td><td>${esc(x.posologie)}</td><td>${esc(x.heures.join(", "))}</td></tr>`).join("")}</table></div>`);
  },

  // ---------- PATIENT : assurance CNAM (SOAP via l'orchestrateur) ----------
  async assurance() {
    const opt = ACTES.map(a => `<option value="${a}">${a} - ${t("act_" + a)}</option>`).join("");
    view(`<div class="card"><div class="row"><select id="ac">${opt}</select><button id="chk">${t("check")}</button></div>
      <div class="row"><select id="a1">${opt}</select><span>${t("vs")}</span><select id="a2">${opt}</select><button class="gray" id="cmp">${t("compare")}</button></div>
      <div id="res"></div></div>
      <div class="card"><h3>${t("history")}</h3><div id="hist"></div></div>`);
    const pid = S.user.patientId;
    $("a2").value = "Z";
    $("chk").onclick = safe(async () => { $("res").innerHTML = droitsHtml(await api(`/orchestrateur/droits?patientId=${pid}&acte=${$("ac").value}`)); });
    $("cmp").onclick = safe(async () => {
      const d = await api(`/orchestrateur/comparer?patientId=${pid}&a=${$("a1").value}&b=${$("a2").value}`);
      $("res").innerHTML = `<p>${esc(d.message)}</p>`;
    });
    $("hist").innerHTML = tableauFeuilles(await api("/orchestrateur/historique?patientId=" + pid));
  },

  // ---------- PATIENT : ma santé (GraphQL : constantes, traitement, alertes) ----------
  async sante() {
    const d = await api("/orchestrateur/ma-sante?jours=7");
    const fc = d.constantes.map(c => c.frequenceCardiaque).reverse();
    view(`<div class="card"><div class="tiles">
        <div class="tile"><small>${t("service")}</small><b class="sm">${esc(d.service)}</b></div>
        <div class="tile"><small>${t("pathology")}</small><b class="sm">${esc(d.pathologie)}</b></div>
        <div class="tile"><small>${t("risk")}</small><b class="sm">${badge(d.risque)}</b></div></div>
      <p><b>${t("treatment")} :</b> ${esc(d.traitement.join(", "))}</p>
      <p><b>${t("alerts")} :</b> ${d.alertes.length ? d.alertes.map(a => esc(a.date + " " + label("t_", a.type))).join(" ; ") : t("none")}</p></div>
      <div class="card"><h3>${t("trend")}</h3>${spark(fc)}</div>
      <div class="card"><h3>${t("vitals")}</h3><table><tr><th>${t("date")}</th><th>${t("fc")}</th><th>SpO2</th><th>${t("temp")}</th></tr>
      ${d.constantes.map(c => `<tr><td>${c.date}</td><td>${c.frequenceCardiaque} bpm</td><td>${c.spo2}%</td><td>${num(c.temperature, 1)} °C</td></tr>`).join("")}</table></div>`);
  },

  // ---------- PATIENT : assistant agent ----------
  assistant() {
    view(`<div class="card"><div id="chat"></div><div id="conf"></div>
      <div class="row"><input id="msg" placeholder="${t("ask")}"><button id="bs">${t("send")}</button></div></div>`);
    add("bot", t("hello"));
    $("bs").onclick = safe(sendMsg); $("msg").onkeydown = e => { if (e.key === "Enter") safe(sendMsg)(); };
  },

  // ---------- PATIENT : urgence + carte ----------
  async urgence() {
    view(`<div class="card"><button class="red" id="sos">${t("sos")}</button><h4>${t("steps")}</h4><ul class="steps" id="steps"></ul><p id="eta"></p><div id="map"></div></div>`);
    $("sos").onclick = safe(async () => {
      const iv = await api("/orchestrateur/urgence", "POST", { patientId: S.user.patientId });
      $("steps").innerHTML = iv.steps.map(s => `<li>${esc(s)}</li>`).join("");
      S.urgence = iv.urgenceId; track(iv.urgenceId);
    });
    if (S.urgence) track(S.urgence); else initMap(36.8065, 10.1815);
  },

  // ---------- PATIENT : rappels ----------
  async rappels() {
    const r = await api("/rest/rappels?patientId=" + S.user.patientId);
    view(`<div class="card"><button class="gray" onclick="Notification.requestPermission()">${t("enableNotif")}</button>
      <table>${r.map(x => `<tr><td>${x.type === "med" ? t("remMed") : t("remRdv")}</td><td>${esc(x.heure)}</td><td>${esc(x.texte)}</td></tr>`).join("")}</table></div>`);
  },

  // ---------- PATIENT : profil ----------
  async profil() {
    const p = await api("/rest/patients/" + S.user.patientId);
    view(`<div class="card"><div class="form"><label>${t("name")}</label><input value="${esc(p.nom)}" disabled>
      <label>${t("email")}</label><input id="em" value="${esc(p.email)}"><label>${t("phone")}</label><input id="ph" value="${esc(p.telephone)}">
      <label>${t("address")}</label><input id="ad" value="${esc(p.adresse)}"></div><p><button id="sv">${t("save")}</button></p></div>`);
    $("sv").onclick = safe(async () => {
      await api("/rest/patients/" + p.id, "PUT", { email: $("em").value, telephone: $("ph").value, adresse: $("ad").value });
      toast(t("saved"));
    });
  },

  // ---------- MÉDECIN : tableau de bord (GraphQL, filtres dynamiques) ----------
  async dashboard() {
    view(`<div class="card"><h3>${t("filters")}</h3><div class="row">
      <input id="fs" placeholder="${t("service")}"><input id="fp" placeholder="${t("pathology")}">
      <select id="fr"><option value="">${t("risk")} : ${t("all")}</option>${["ELEVE", "MOYEN", "FAIBLE"].map(r => `<option value="${r}">${label("r_", r)}</option>`).join("")}</select>
      <button id="fb">${t("search")}</button></div><p class="mut">${t("clickRow")}</p><table id="pt"></table></div><div id="detail"></div>`);
    const load = safe(async () => {
      const d = await gql(`query($s:String,$p:String,$r:Risque){ patients(service:$s,pathologie:$p,risque:$r){ id nom age service pathologie risque constantes(limit:1){frequenceCardiaque spo2} } }`,
        { s: $("fs").value || null, p: $("fp").value || null, r: $("fr").value || null });
      $("pt").innerHTML = `<tr><th>${t("patient")}</th><th>${t("age")}</th><th>${t("service")}</th><th>${t("pathology")}</th><th>${t("fc")}</th><th>SpO2</th><th>${t("risk")}</th></tr>` +
        d.patients.map(p => `<tr class="click" onclick="detail('${p.id}',3)"><td>${esc(p.nom)}</td><td>${p.age}</td><td>${esc(p.service)}</td><td>${esc(p.pathologie)}</td>
          <td>${p.constantes[0].frequenceCardiaque}</td><td>${p.constantes[0].spo2}%</td><td>${badge(p.risque)}</td></tr>`).join("");
    });
    $("fb").onclick = load; load();
  },

  // ---------- MÉDECIN : surveillance en direct (gRPC) ----------
  async surveillance() {
    view(`<div class="card"><h3>${t("liveTitle")}</h3><table id="lv"></table></div>`);
    const ps = (await gql("{ patients { id nom risque } }")).patients;
    const refresh = safe(async () => {
      const etats = await Promise.all(ps.map(p => api("/orchestrateur/capteur/" + p.id)));
      $("lv").innerHTML = `<tr><th>${t("patient")}</th><th>${t("sensor")}</th><th>${t("fc")}</th><th>SpO2</th><th>${t("temp")}</th><th>${t("status")}</th></tr>` +
        ps.map((p, i) => {
          const e = etats[i], crit = e.connecte && (e.frequenceCardiaque > 130 || e.frequenceCardiaque < 40 || e.spo2 < 90);
          return `<tr><td>${esc(p.nom)}</td><td>${e.connecte ? t("connected") : t("disconnected")}</td>
            <td>${e.connecte ? e.frequenceCardiaque : "-"}</td><td>${e.connecte ? e.spo2 + "%" : "-"}</td><td>${e.connecte ? num(e.temperature, 1) : "-"}</td>
            <td>${e.connecte ? `<span class="badge ${crit ? "ELEVE" : "FAIBLE"}">${crit ? t("critical") : t("normal")}</span>` : "-"}</td></tr>`;
        }).join("");
    });
    refresh(); S.timers.push(setInterval(refresh, 3000));
  },

  // ---------- MÉDECIN / ADMIN : fiches d'intervention enrichies (GraphQL) ----------
  async interventions() {
    view(`<div class="card"><p class="mut">${t("clickRow")}</p><table id="fi"></table></div><div id="fiche"></div>${S.user.role === "admin" ? `<div class="card"><h3>${t("journal")}</h3><div id="jr"></div></div>` : ""}`);
    let fiches = [];
    const load = safe(async () => {
      fiches = (await gql(`{ fichesIntervention { id patientNom date type valeur couvertureCnam ambulance etaMinutes statut
        patient { age service pathologie risque traitement alertes{date type} constantes(limit:1){frequenceCardiaque spo2} } } }`)).fichesIntervention;
      $("fi").innerHTML = `<tr><th>#</th><th>${t("patient")}</th><th>${t("date")}</th><th>${t("type")}</th><th>${t("value")}</th><th>CNAM</th><th>${t("ambulance")}</th><th>${t("status")}</th></tr>` +
        fiches.map((f, i) => `<tr class="click" onclick="fiche(${i})"><td>${f.id}</td><td>${esc(f.patientNom)}</td><td>${esc(f.date.replace("T", " "))}</td><td>${esc(label("t_", f.type))}</td><td>${esc(f.valeur)}</td>
          <td>${esc(f.couvertureCnam)}</td><td>${esc(f.ambulance)} (${f.etaMinutes} ${t("min")})</td><td>${esc(label("s_", f.statut))}</td></tr>`).join("");
      window.fiche = i => {   // fiche enrichie : intervention + dossier patient, obtenus en UNE requête GraphQL
        const f = fiches[i], p = f.patient;
        $("fiche").innerHTML = `<div class="card"><h3>${t("enriched")} - ${esc(f.patientNom)}</h3>
          <p><b>${esc(label("t_", f.type))}</b> : ${esc(f.valeur)} | CNAM : ${esc(f.couvertureCnam)} | ${esc(f.ambulance)} (${f.etaMinutes} ${t("min")})</p>
          <p>${t("age")} : ${p.age} | ${t("service")} : ${esc(p.service)} | ${t("pathology")} : ${esc(p.pathologie)} | ${t("risk")} : ${badge(p.risque)}</p>
          <p><b>${t("treatment")} :</b> ${esc(p.traitement.join(", "))}</p>
          <p><b>${t("alerts")} :</b> ${p.alertes.map(a => esc(a.date.replace("T", " ") + " " + label("t_", a.type))).join(" ; ") || t("none")}</p>
          <p><b>${t("vitals")} :</b> ${p.constantes[0].frequenceCardiaque} bpm, SpO2 ${p.constantes[0].spo2}%</p></div>`;
      };
    });
    await load(); S.timers.push(setInterval(load, 4000));
    if (S.user.role === "admin") {
      const jr = safe(async () => {
        const l = await api("/orchestrateur/interventions");
        $("jr").innerHTML = l.map(iv => `<div class="log"><b>${esc(iv.id)} - ${esc(iv.patientNom)} - ${esc(label("t_", iv.type))}</b> <small>${esc(iv.date.replace("T", " "))}</small>
          <ul class="steps">${iv.steps.map(s => `<li>${esc(s)}</li>`).join("")}</ul></div>`).join("") || t("none");
      });
      jr(); S.timers.push(setInterval(jr, 5000));
    }
  },

  // ---------- MÉDECIN : actes, droits, feuilles de soins, comparaison (SOAP) ----------
  async actes() {
    const ps = (await gql("{ patients { id nom } }")).patients;
    const opt = ACTES.map(a => `<option value="${a}">${a} - ${t("act_" + a)}</option>`).join("");
    view(`<div class="card"><div class="row"><select id="pp">${ps.map(p => `<option value="${p.id}">${esc(p.nom)} (${p.id})</option>`).join("")}</select>
      <select id="ac">${opt}</select><input id="mt" type="number" value="30" style="max-width:110px">
      <button id="vr" class="gray">${t("check")}</button><button id="em">${t("issue")}</button></div>
      <div class="row"><select id="a1">${opt}</select><span>${t("vs")}</span><select id="a2">${opt}</select><button class="gray" id="cmp">${t("compare")}</button></div>
      <div id="out"></div></div><div class="card"><h3>${t("history")}</h3><div id="hist"></div></div>`);
    $("a2").value = "Z";
    const hist = safe(async () => { $("hist").innerHTML = tableauFeuilles(await api("/orchestrateur/historique?patientId=" + $("pp").value)); });
    $("pp").onchange = hist; hist();
    $("vr").onclick = safe(async () => { $("out").innerHTML = droitsHtml(await api(`/orchestrateur/droits?patientId=${$("pp").value}&acte=${$("ac").value}`)); });
    $("cmp").onclick = safe(async () => { $("out").innerHTML = `<p>${esc((await api(`/orchestrateur/comparer?patientId=${$("pp").value}&a=${$("a1").value}&b=${$("a2").value}`)).message)}</p>`; });
    $("em").onclick = safe(async () => {
      const f = await api("/orchestrateur/feuille-de-soins", "POST", { patientId: $("pp").value, acte: $("ac").value, montant: Number($("mt").value) });
      $("out").innerHTML = `<p>${t("issued")} : ${esc(f.numero)} - ${t("refunded")} : ${esc(f.montantRembourse)}</p>`; hist();
    });
  },

  // ---------- ADMIN : état des 4 services + statistiques ----------
  async services() {
    view(`<div class="card"><h3>${t("services")}</h3><div id="sv"></div></div><div class="card"><h3>${t("stats")}</h3><div id="st"></div>
      <p><select id="dp"><option>P001</option><option>P002</option><option>P003</option></select> <button class="gray" id="dm">${t("demoCrise")}</button></p></div>`);
    const load = safe(async () => {
      const s = await api("/orchestrateur/services"), st = await api("/orchestrateur/stats");
      $("sv").innerHTML = `<table>${Object.entries(s).map(([k, v]) => `<tr><td>${k}</td><td><span class="badge ${v}">${v}</span></td></tr>`).join("")}</table>`;
      $("st").innerHTML = `<div class="tiles"><div class="tile"><small>${t("rdvs")}</small><b>${st.rendezVous}</b></div><div class="tile"><small>${t("free2")}</small><b>${st.creneauxLibres}</b></div>
        <div class="tile"><small>${t("urg")}</small><b>${st.urgences}</b></div><div class="tile"><small>${t("pat")}</small><b>${st.patients}</b></div>
        <div class="tile"><small>${t("interventions")}</small><b>${st.interventions}</b></div></div>`;
    });
    $("dm").onclick = safe(() => api("/orchestrateur/simuler-crise/" + $("dp").value, "POST"));
    load(); S.timers.push(setInterval(load, 5000));
  },

  // ---------- ADMIN : ressources (ambulances, rendez-vous, urgences) via REST ----------
  async ressources() {
    const [amb, rdvs, urg] = await Promise.all([api("/rest/ambulances"), api("/rest/appointments/all"), api("/rest/urgences")]);
    view(`<div class="card"><h3>${t("ambulances")}</h3><table><tr><th>${t("name")}</th><th>${t("position")}</th></tr>
        ${amb.map(a => `<tr><td>${esc(a.nom)}</td><td>${num(a.lat, 4)}, ${num(a.lng, 4)}</td></tr>`).join("")}</table></div>
      <div class="card"><h3>${t("urg")}</h3><table><tr><th>#</th><th>${t("patient")}</th><th>${t("ambulance")}</th><th>${t("status")}</th><th>${t("eta")}</th></tr>
        ${urg.map(u => `<tr><td>${esc(u.id)}</td><td>${esc(u.patientId)}</td><td>${esc(u.ambulance)}</td><td>${esc(u.statut)}</td><td>${u.etaSeconds} ${t("sec")}</td></tr>`).join("") || `<tr><td>${t("none")}</td></tr>`}</table></div>
      <div class="card"><h3>${t("allRdv")}</h3><table><tr><th>${t("patient")}</th><th>${t("doctor")}</th><th>${t("specialty")}</th><th>${t("date")}</th></tr>
        ${rdvs.map(r => `<tr><td>${esc(r.patientId)}</td><td>${esc(r.medecin)}</td><td>${esc(r.specialite)}</td><td>${esc(r.date)}</td></tr>`).join("") || `<tr><td>${t("none")}</td></tr>`}</table></div>`);
  }
};

// ===================== Fonctions communes =====================
const ACTES = ["C", "CS", "ECG", "Z", "K", "AMB"];

window.bookSlot = safe(async id => { await api("/rest/appointments", "POST", { patientId: S.user.patientId, slotId: id }); VIEWS.rdv(); });
window.cancelApp = safe(async id => { await api("/rest/appointments/" + id, "DELETE"); VIEWS.rdv(); });
window.moveApp = safe(async id => { await api("/rest/appointments/" + id, "PUT", { slotId: Number($("mv" + id).value) }); VIEWS.rdv(); });

// Dossier patient complet en UNE requête GraphQL ; "h" = nombre de soins d'historique demandés (agrégation à la demande)
window.detail = safe(async (id, h) => {
  const d = (await gql(`query($id:ID!,$h:Int){ patient(id:$id){ nom age service pathologie risque traitement alertes{date type gravite}
      constantes(limit:7){date frequenceCardiaque spo2 temperature} historique(limit:$h){date acte medecin} } }`, { id, h })).patient;
  $("detail").innerHTML = `<div class="card"><h3>${t("details")} - ${esc(d.nom)}</h3>
    <p>${t("age")} : ${d.age} | ${t("service")} : ${esc(d.service)} | ${t("pathology")} : ${esc(d.pathologie)} | ${t("risk")} : ${badge(d.risque)}</p>
    <p><b>${t("treatment")} :</b> ${esc(d.traitement.join(", "))}</p>
    <p><b>${t("alerts")} :</b> ${d.alertes.length ? d.alertes.map(a => esc(a.date.replace("T", " ") + " " + label("t_", a.type))).join(" ; ") : t("none")}</p>
    <h4>${t("vitals")}</h4><table><tr><th>${t("date")}</th><th>${t("fc")}</th><th>SpO2</th><th>${t("temp")}</th></tr>
    ${d.constantes.map(c => `<tr><td>${c.date}</td><td>${c.frequenceCardiaque}</td><td>${c.spo2}%</td><td>${num(c.temperature, 1)}</td></tr>`).join("")}</table>
    <h4>${t("care")}</h4><table>${d.historique.map(x => `<tr><td>${x.date}</td><td>${esc(x.acte)}</td><td>${esc(x.medecin)}</td></tr>`).join("")}</table>
    ${h < 10 ? `<p><button class="gray" onclick="detail('${id}',10)">${t("loadMore")}</button></p>` : ""}</div>`;
  $("detail").scrollIntoView({ behavior: "smooth" });
});

function droitsHtml(d) {
  return d.droitsOuverts === "true"
    ? `<p><b>${t("covered")}</b> - ${esc(d.libelle)} (${esc(d.codeActe)}) - ${t("rate")} : <b>${esc(d.tauxRemboursement)}%</b> - ${esc(d.vignetteCnam)}</p>`
    : `<p><b>${t("notCovered")}</b> - ${esc(d.message)}</p>`;
}
function tableauFeuilles(h) {
  return `<table><tr><th>${t("number")}</th><th>${t("act")}</th><th>${t("amount")}</th><th>${t("refunded")}</th><th>${t("date")}</th><th>${t("certified")}</th></tr>` +
    h.map(f => `<tr><td>${esc(f.numero)}</td><td>${esc(f.codeActe)} - ${esc(f.libelle)}</td><td>${num(f.montant, 3)}</td><td>${num(f.montantRembourse, 3)}</td><td>${esc(f.dateEmission.replace("T", " "))}</td><td>${f.certifie === "true" ? t("yesW") : ""}</td></tr>`).join("") + "</table>";
}
// Mini-courbe en SVG
function spark(v) {
  const w = 600, h = 120, min = Math.min(...v) - 2, max = Math.max(...v) + 2;
  const pts = v.map((y, i) => `${(i / (v.length - 1 || 1)) * (w - 20) + 10},${h - 10 - ((y - min) / (max - min)) * (h - 20)}`).join(" ");
  return `<svg viewBox="0 0 ${w} ${h}" class="spark"><polyline points="${pts}" fill="none" stroke="currentColor" stroke-width="3"/>
    ${v.map((y, i) => `<circle cx="${(i / (v.length - 1 || 1)) * (w - 20) + 10}" cy="${h - 10 - ((y - min) / (max - min)) * (h - 20)}" r="4" fill="currentColor"><title>${y} bpm</title></circle>`).join("")}</svg>`;
}

// ---------- Assistant : chat + confirmation ----------
function add(cls, txt, tools) {
  const d = document.createElement("div"); d.className = "msg " + cls; d.textContent = txt;   // textContent : pas de HTML injecté
  if (tools && tools.length) { const s = document.createElement("div"); s.className = "tag"; s.textContent = "Outils : " + tools.join(", "); d.appendChild(s); }
  $("chat").appendChild(d); $("chat").scrollTop = 1e9;
}
function afficherReponse(r) {
  add("bot", r.reply, r.tools);
  $("conf").innerHTML = r.pending ? `<div class="row"><button id="y">${t("yes")}</button><button class="gray" id="n">${t("no")}</button></div>` : "";
  if (r.pending) { $("y").onclick = safe(() => confirmer(true)); $("n").onclick = safe(() => confirmer(false)); }
}
async function sendMsg() {
  const m = $("msg").value.trim(); if (!m) return;
  $("msg").value = ""; add("me", m);
  afficherReponse(await api("/assistant/chat", "POST", { message: m, lang: S.lang }));
}
async function confirmer(ok) {
  add("me", ok ? t("yes") : t("no"));
  afficherReponse(await api("/assistant/confirm", "POST", { accepted: ok, lang: S.lang }));
}

// ---------- Carte : patient + ambulance qui se déplace ----------
function initMap(lat, lng) {
  if (S.map) S.map.remove();
  S.map = L.map("map").setView([lat, lng], 13);
  L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", { attribution: "OpenStreetMap" }).addTo(S.map);
}
function track(urgenceId) {
  let mP, mA, line;
  const maj = safe(async () => {
    const u = await api("/rest/urgences/" + urgenceId);
    if (!mP) {
      initMap(u.patientLat, u.patientLng);
      mP = L.marker([u.patientLat, u.patientLng]).addTo(S.map).bindPopup("Patient");
      mA = L.marker([u.currentLat, u.currentLng]).addTo(S.map).bindPopup(u.ambulance).openPopup();
      line = L.polyline([[u.currentLat, u.currentLng], [u.patientLat, u.patientLng]], { color: "red" }).addTo(S.map);
    }
    mA.setLatLng([u.currentLat, u.currentLng]);
    line.setLatLngs([[u.currentLat, u.currentLng], [u.patientLat, u.patientLng]]);
    $("eta").textContent = u.ambulance + " - " + (u.statut === "ARRIVEE" ? t("arrived") : t("eta") + " " + u.etaSeconds + " " + t("sec"));
  });
  maj(); S.timers.push(setInterval(maj, 3000));
}

// ---------- Rappels (médicaments + rendez-vous) ----------
async function startReminders() {
  S.remStarted = true;
  let liste = [];
  const charger = safe(async () => { liste = await api("/rest/rappels?patientId=" + S.user.patientId); });
  await charger(); setInterval(charger, 5 * 60 * 1000);
  setInterval(() => {   // vérifie toutes les 20 s
    const now = new Date(), hm = now.toTimeString().slice(0, 5);
    liste.forEach(r => {
      let declencher = false;
      if (r.type === "med") declencher = r.heure === hm;                                                       // heure exacte
      else { const diff = new Date(r.heure.replace(" ", "T")) - now; declencher = diff > 0 && diff < 3600000; }   // RDV dans l'heure
      const cle = r.type + r.heure + r.texte + (r.type === "med" ? now.toDateString() + hm : "");
      if (declencher && !S.fired[cle]) {
        S.fired[cle] = true;
        const txt = (r.type === "med" ? t("remMed") : t("remRdv")) + " : " + r.texte;
        toast(txt);
        if ("Notification" in window && Notification.permission === "granted") new Notification(txt);
      }
    });
  }, 20000);
}

loginView();
