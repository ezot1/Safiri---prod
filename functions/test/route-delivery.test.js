const test = require("node:test");
const assert = require("node:assert/strict");
const { recipients, deliver } = require("../src/route-delivery");

function directory() {
  const tables = {
    admins: [{id:"dispatch"}],
    students: [
      {assignedBusPlate:"A1", parentUid:"alice"},
      {assignedBusPlate:"A1", parentUid:"alice"},
      {assignedBusPlate:"B2", parentUid:"bob"},
    ],
    drivers: [
      {id:"assigned", busPlate:"A1", active:true},
      {id:"suspended", busPlate:"A1", active:false},
      {id:"elsewhere", busPlate:"B2", active:true},
    ],
  };
  const query = rows => ({
    get: async () => ({docs: rows.map(row => ({id:row.id, get:key => row[key]}))}),
    where: (key,op,value) => {
      assert.equal(op, "==");
      return query(rows.filter(row => row[key] === value));
    },
  });
  return {collection: name => query(tables[name])};
}

test("driver SOS targets dispatch and the current bus families once", async () => {
  const {audience, parents} = await recipients(directory(), {authorUid:"assigned", busPlate:"A1"});
  assert.deepEqual([...audience], ["dispatch", "alice"]);
  assert.deepEqual([...parents], ["alice"]);
  assert.deepEqual([...(await recipients(directory(), {authorUid:"dispatch", busPlate:"A1"})).audience],
    ["alice", "assigned"]);
});

test("unscoped legacy alerts cannot reach unrelated families", async () => {
  const {audience, parents} = await recipients(directory(), {authorUid:"assigned"});
  assert.deepEqual([...audience], ["dispatch"]);
  assert.equal(parents.size, 0);
});

test("FCM batches bind each message to the current user and prune only invalid tokens", async () => {
  const removed = [];
  const sizes = [];
  const db = {collection: () => ({doc: uid => ({collection: () => ({
    get: async () => ({docs:Array.from({length:501}, (_,i) => ({
      get:key => ({token:uid+i, platform:"android"})[key],
      ref:{delete:async () => removed.push(i)}
    }))})
  })})})};
  const messaging = {sendEach: async messages => {
    sizes.push(messages.length);
    for (const item of messages) {
      assert.equal(item.notification, undefined);
      assert.equal(item.data.recipientUid, "alice");
    }
    return {responses: messages.map(({token}) => token === "alice0"
      ? {success:false, error:{code:"messaging/registration-token-not-registered"}}
      : token === "alice500" ? {success:false, error:{code:"messaging/unavailable"}} : {success:true})};
  }};
  await assert.rejects(deliver(db, messaging, ["alice"], {type:"bus_alert"}), /Temporary push failure/);
  assert.deepEqual(sizes, [500,1]);
  assert.deepEqual(removed, [0]);
});
