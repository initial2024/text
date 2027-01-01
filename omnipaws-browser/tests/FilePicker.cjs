// Exercise only the local acceptance-page checks. No WebView or Android emulation.
const fs = require("node:fs"), vm = require("node:vm"), assert = require("node:assert/strict");
const {webcrypto} = require("node:crypto");
const {File} = require("node:buffer");
const source = fs.readFileSync(__dirname + "/FilePicker.html", "utf8").split("<script>")[1].split("</script>")[0];
const scope = {crypto: webcrypto, document: {getElementById: () => ({addEventListener(){}})}};
vm.runInNewContext(source, scope);
function sample(ext) {
  const name = "Paws-test." + ext;
  return new File([fs.readFileSync(process.argv[2] + "/" + name)], name);
}
(async function() {
  const png = sample("png"), txt = sample("txt");
  const ok = "合成文件读取和校验通过";
  assert.equal(await scope.check([png], false), ok);
  assert.equal(await scope.check([txt, png], true), ok);
  assert.equal(await scope.check([txt], false), "非预期样本");
  assert.equal(await scope.check([png, png], true), "非预期样本");
  assert.equal(await scope.check([png, txt], false), "数量不符");
  assert.equal(await scope.check([new File([Buffer.alloc(68)], png.name)], false), "内容不符");
  assert.equal(await scope.check([{name: "other", arrayBuffer(){throw Error("unexpected read");}}], false), "非预期样本");
  console.log("FILE_PAGE_PASS checks=7 fixture=LOCAL_JS network=NONE picker=NOT_TESTED");
})().catch(error => { console.error(error); process.exitCode=1; });
