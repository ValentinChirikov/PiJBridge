import { test } from "node:test";
import assert from "node:assert/strict";
import { PermissionGate, versionHasAutoApprove } from "../src/permissions.ts";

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

// ---- auto-approve build (version) signal ----

test("versionHasAutoApprove matches only string versions containing the marker", () => {
  assert.equal(versionHasAutoApprove("46.2.0-auto-approve.1"), true);
  assert.equal(versionHasAutoApprove("46.1.0"), false);
  assert.equal(versionHasAutoApprove(undefined), false);
  assert.equal(versionHasAutoApprove(46), false);
});

test("build marker alone -> diff stays (capability, not session auto-approve)", () => {
  const g = new PermissionGate([]);
  g.markAutoApproveBuild();
  assert.equal(g.shouldSkipDiff, false, "ask mode must keep IDE review (tofix #4, option A)");
});

test("build marker + runtime auto_approved skips; user-prompt decision restores review", () => {
  const g = new PermissionGate([]);
  g.markAutoApproveBuild();
  g.observe({ resolution: "auto_approved", forwarding: null });
  assert.equal(g.shouldSkipDiff, true);
  g.observe({ resolution: "user_approved" });
  assert.equal(g.shouldSkipDiff, false, "no permanent latch");
});

test("build marker + --auto-approve flag skips at launch", () => {
  const g = new PermissionGate(["pi", "--auto-approve"]);
  g.markAutoApproveBuild();
  assert.equal(g.shouldSkipDiff, true);
});

// ---- authorizerChain (permission-judge) resolutions ----

test("local authorizer_allowed (judge chain) -> skip diff", () => {
  const g = new PermissionGate([]);
  g.markPresent();
  g.observe({ resolution: "authorizer_allowed", forwarding: null });
  assert.equal(g.shouldSkipDiff, true);
});

test("forwarded authorizer_allowed does not cover own asks", () => {
  const g = new PermissionGate([]);
  g.observe({ resolution: "authorizer_allowed", forwarding: { requesterAgentName: "child", requesterSessionId: "s2" } });
  assert.equal(g.shouldSkipDiff, false);
});

test("user-prompt decision after authorizer_allowed turns it off", () => {
  const g = new PermissionGate([]);
  g.observe({ resolution: "authorizer_allowed" });
  assert.equal(g.shouldSkipDiff, true);
  g.observe({ resolution: "user_approved" });
  assert.equal(g.shouldSkipDiff, false);
});

test("prompt_unanswered (human was prompted) turns auto-approve off", () => {
  const g = new PermissionGate(["pi", "--auto-approve"]);
  g.markPresent();
  assert.equal(g.shouldSkipDiff, true);
  g.observe({ resolution: "prompt_unanswered" });
  assert.equal(g.shouldSkipDiff, false);
});

test("authorizer_denied / gate_error carry no skip signal", () => {
  const g = new PermissionGate([]);
  g.observe({ resolution: "authorizer_denied" });
  g.observe({ resolution: "gate_error" });
  assert.equal(g.shouldSkipDiff, false);
});
