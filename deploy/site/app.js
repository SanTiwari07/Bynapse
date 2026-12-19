const examples = {
  meeting: [
    "My meeting is at 4 PM in Juhu.",
    "Actually, my meeting moved to 5 PM.",
    "Meri meeting kab aur kahan hai?",
    "When is my flight?"
  ],
  packing: [
    "I need to pack my laptop, charger and bottle.",
    "I packed my laptop and bottle.",
    "What is left to pack?",
    "I unpacked my bottle.",
    "What is left to pack?"
  ],
  private: ["My PIN is 4829.", "What is my PIN?", "What have I stored?"]
};
const element = id => document.getElementById(id);
const topics = [...document.querySelectorAll("[data-topic]")];
const question = element("question");
const log = element("messages");
const suggest = element("suggest");
const send = element("ask").querySelector("button");
const statusText = element("status");
let worker, timeout, pending, prompts;
let id = 0;

function show(text, mine = false, proof = "") {
  const bubble = document.createElement("div");
  bubble.className = mine ? "message mine" : "message";
  bubble.textContent = text;
  if (proof) {
    const details = document.createElement("details");
    const summary = document.createElement("summary");
    summary.textContent = "How do you know?";
    details.append(summary, document.createTextNode(proof));
    details.addEventListener("toggle", () => { if (details.open) log.scrollTop = log.scrollHeight; });
    bubble.append(details);
  }
  log.append(bubble);
  log.scrollTop = log.scrollHeight;
}

function controls(enabled) {
  question.disabled = !enabled;
  send.disabled = !enabled || !question.value.trim();
  suggest.hidden = !enabled || !prompts.length;
  suggest.querySelector("span").textContent = prompts[0] || "";
}

function failed() {
  clearTimeout(timeout);
  worker?.terminate();
  worker = null;
  pending = "";
  controls(false);
  statusText.textContent = "Paused";
  show("The demo couldn’t finish. Tap Reset to start again, or try the Android app.");
}

function ask(text) {
  if (pending || !text) return;
  pending = text;
  if (text === prompts[0]) prompts.shift();
  else prompts = [];
  question.value = "";
  controls(false);
  statusText.textContent = "Thinking…";
  timeout = setTimeout(failed, 6000);
  worker.postMessage({id, text});
}

function start(topic) {
  clearTimeout(timeout);
  id++;
  log.replaceChildren();
  pending = question.value = "";
  prompts = [...(examples[topic] || [])];
  controls(false);
  topics.forEach(button => button.setAttribute("aria-pressed", String(button.dataset.topic === topic)));
  statusText.textContent = "Loading…";
  try {
    const instance = worker ??= new Worker("worker.js");
    timeout = setTimeout(failed, 25000);
    instance.onerror = () => { if (instance === worker) failed(); };
    instance.onmessage = ({data}) => {
      if (instance !== worker || data.id !== id) return;
      clearTimeout(timeout);
      if (data.error) return failed();
      if (data.ready) {
        if (prompts.length) return ask(prompts[0]);
        show("Fresh chat. Tell me a meeting time or what you need to pack.");
      } else {
        show(data.hidden ? "Private message hidden" : pending, true);
        show(data.answer, false, data.evidence);
        pending = "";
      }
      statusText.textContent = "On this device";
      controls(true);
    };
    instance.postMessage({id, text: null});
  } catch { failed(); }
}

topics.forEach(button => button.addEventListener("click", () => {
  start(button.dataset.topic);
  if (matchMedia("(max-width: 880px)").matches) log.parentElement.scrollIntoView({block: "nearest"});
}));
element("reset").addEventListener("click", () => start());
suggest.addEventListener("click", () => ask(prompts[0]));
question.addEventListener("input", () => { send.disabled = !question.value.trim(); });
element("ask").addEventListener("submit", event => {
  event.preventDefault();
  ask(question.value.trim());
});
start("meeting");
