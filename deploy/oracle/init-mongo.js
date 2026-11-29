const analytics = db.getSiblingDB("gatekeeper_analytics");
const password = process.env.GATEKEEPER_VM_MONGO_PASSWORD;
if (!password) {
  throw new Error("GATEKEEPER_VM_MONGO_PASSWORD is required");
}
analytics.createUser({
  user: "gatekeeper_analytics",
  pwd: password,
  roles: [{ role: "readWrite", db: "gatekeeper_analytics" }]
});
