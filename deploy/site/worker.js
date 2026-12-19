// Replace the entire in-memory session on reset, even when the network is gone.
importScripts("buddy.js");
self.onmessage = ({data: {id, text}}) => {
  try {
    if (text === null) {
      self.resetBuddy();
      return self.postMessage({id, ready: true});
    }
    const answer = self.askBuddy(text);
    self.postMessage({id, answer, hidden: self.hideInput(), evidence: self.evidence()});
  } catch {
    self.postMessage({id, error: true});
  }
};
