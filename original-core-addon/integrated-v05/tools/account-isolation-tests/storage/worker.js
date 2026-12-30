// The registration scope is confined to the run's empty worker/ directory.
// There is no fetch handler, network access, or client enumeration.
self.addEventListener("message", event => {
  const home = new URL("./", self.location.href);
  if (event.source?.url !== home.href || event.ports.length !== 1 ||
      event.data?.kind !== "probe" || !Number.isInteger(event.data.challenge)) return;
  event.ports[0].postMessage({
    challenge: event.data.challenge,
    marker: self.location.search.slice(1)
  });
});
