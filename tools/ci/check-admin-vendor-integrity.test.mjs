import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import test, { afterEach } from "node:test";
import { checkAdminVendorIntegrity } from "./check-admin-vendor-integrity.mjs";

const sandboxes = [];

afterEach(() => {
  for (const dir of sandboxes.splice(0)) rmSync(dir, { recursive: true, force: true });
});

function sandboxRoot() {
  const dir = mkdtempSync(path.join(tmpdir(), "vendor-integrity-"));
  sandboxes.push(dir);
  return dir;
}

function createFixture(body, { handlerAttr = "" } = {}) {
  const root = sandboxRoot();
  const vendorPkg = path.join(root, "backend/src/main/resources/static/vendor/demo");
  const adminTpl = path.join(root, "backend/src/main/resources/templates/admin");
  const opTpl = path.join(root, "backend/src/main/resources/templates/operator");
  mkdirSync(vendorPkg, { recursive: true });
  mkdirSync(adminTpl, { recursive: true });
  mkdirSync(opTpl, { recursive: true });
  const js = Buffer.from(body, "utf8");
  const sha256 = createHash("sha256").update(js).digest("hex");
  const sri = `sha384-${createHash("sha384").update(js).digest("base64")}`;
  writeFileSync(path.join(vendorPkg, "demo.min.js"), js);
  writeFileSync(path.join(vendorPkg, "SHA256SUMS.txt"), `${sha256}  demo.min.js\n`);
  writeFileSync(
    path.join(adminTpl, "index.html"),
    `<script src="/vendor/demo/demo.min.js" integrity="${sri}" crossorigin="anonymous"></script><div${handlerAttr}></div>`,
  );
  writeFileSync(path.join(opTpl, "index.html"), "<html></html>");
  return { root, vendorPkg, adminTpl };
}

test("checkAdminVendorIntegrity fails closed when vendor or template roots are missing", () => {
  const empty = sandboxRoot();
  assert.throws(() => checkAdminVendorIntegrity(empty), /vendor root not found/);
});

test("checkAdminVendorIntegrity passes on matching SHA-256, SRI, crossorigin, and CSP templates", () => {
  const { root } = createFixture("console.log('ok');");
  const result = checkAdminVendorIntegrity(root);
  assert.equal(result.checkedVendorFiles, 1);
  assert.equal(result.checkedTemplateScripts, 1);
});

test("checkAdminVendorIntegrity rejects inline event handlers and checksum mismatches", () => {
  const withHandler = createFixture("console.log('ok');", { handlerAttr: ' onchange="this.form.submit()"' });
  assert.throws(() => checkAdminVendorIntegrity(withHandler.root), /inline event handler is not allowed/);

  const tampered = createFixture("console.log('ok');");
  writeFileSync(path.join(tampered.vendorPkg, "demo.min.js"), "console.log('evil');");
  assert.throws(() => checkAdminVendorIntegrity(tampered.root), /sha256 mismatch/);
});
