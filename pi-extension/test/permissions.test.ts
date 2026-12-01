import { test } from "node:test";
import assert from "node:assert/strict";
import { PermissionGate } from "../src/permissions.ts";

test("no flag, no events -> diff stays", () => {
  const g = new PermissionGate([]);
  assert.equal(g.shouldSkipDiff, false);
});

test("argv flag alone without presence -> diff stays (nothing adjudicates)", () => {
  const g = new PermissionGate(["pi", "--auto-approve", "fix"]);
  assert.equal(g.shouldSkipDiff, false);
});

test("presence + argv flag -> skip diff", () => {
  const g = new PermissionGate(["pi", "--auto-approve"]);
  g.markPresent();
  assert.equal(g.shouldSkipDiff, true);
});

test("local auto_approved decision -> skip diff (and implies presence)", () => {
  const g = new PermissionGate([]);
  g.observe({ resolution: "auto_approved", forwarding: null });
  assert.equal(g.shouldSkipDiff, true);
});

test("forwarded auto_approved decision does not cover own asks", () => {
  const g = new PermissionGate([]);
  g.observe({ resolution: "auto_approved", forwarding: { requester: "child" } });
  assert.equal(g.shouldSkipDiff, false);
});

test("user-prompt decision after auto_approved turns it off", () => {
  const g = new PermissionGate([]);
  g.observe({ resolution: "auto_approved" });
  assert.equal(g.shouldSkipDiff, true);
  g.observe({ resolution: "user_approved" });
  assert.equal(g.shouldSkipDiff, false);
});

test("policy_allow / session_approved carry no auto-approve signal", () => {
  const g = new PermissionGate([]);
  g.observe({ resolution: "policy_allow" });
  g.observe({ resolution: "session_approved" });
  assert.equal(g.shouldSkipDiff, false);
});

test("garbage / undefined events are tolerated", () => {
  const g = new PermissionGate([]);
  g.observe(undefined);
  g.observe({});
  g.observe({ resolution: 123 as any });
  assert.equal(g.shouldSkipDiff, false);
});
