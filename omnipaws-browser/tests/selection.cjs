// Run only the checked-in constant emitted by PageSelection. No imports from web content.
const fs = require("node:fs");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const script = new vm.Script(fs.readFileSync(process.argv[2], "utf8"));
let checks = 0;
function test(change, expected = null) {
    const element = {closest: () => null};
    const document = {body: {contains: () => true}, activeElement: element};
    const node = {parentElement: element, ownerDocument: document, nodeType: 3, data: "A 中文 B"};
    const range = {startContainer: node, endContainer: node, startOffset: 2, endOffset: 4};
    const selection = {rangeCount: 1, isCollapsed: false, getRangeAt: () => range};
    const window = {getSelection: () => selection};
    window.top = window;
    change({element, document, node, range, selection, window});
    assert.equal(script.runInNewContext({window, document}, {timeout: 1000}), expected);
    checks++;
}
test(() => {}, "中文");
test(({window}) => window.top = {});
test(({selection}) => selection.rangeCount++);
test(({selection}) => selection.isCollapsed = true);
test(({range}) => range.endContainer = {});
test(({range}) => range.endOffset = 2003);
test(({node}) => node.ownerDocument = {});
test(({node}) => node.nodeType = 1);
test(({element}) => element.isContentEditable = true);
test(({document}) => document.body.contains = () => false);
test(({document}) => document.activeElement = {isContentEditable: true});
for (const tag of ["input", "textarea", "form", "script", "[contenteditable]", "[role=textbox]"]) {
    test(({element}) => element.closest = selector => selector.split(",").includes(tag));
}
test(({window}) => window.getSelection = () => {throw Error("unavailable");});
console.log("PRIVACY_SELECTION_PASS checks=" + checks + " DOM=SYNTHETIC WebView=NOT_TESTED");
