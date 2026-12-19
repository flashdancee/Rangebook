"use strict";
const test=require('node:test');
const assert=require('node:assert/strict');
const Square=require('../web/square.js');

function packet(marker,...numbers){
  const raw=new DataView(new ArrayBuffer(7+2*numbers.length),4);
  raw.setUint16(0,0x1102);
  raw.setUint8(2,marker);
  numbers.forEach((n,i)=>raw.setInt16(3+2*i,n,true));
  return raw;
}
test('full shot matches the Windows decoder with a nonzero data offset',()=>{
  assert.deepEqual(Square.decode(packet(0x37,5100,1720,-125,6100,-400,6010,-420)),
    {kind:'full',speed:51,vla:17.2,hla:-1.25,spin:6100,axis:4,back:6010,side:-420});
});
test('a putt has no fabricated spin numbers',()=>{
  assert.deepEqual(Square.decode(packet(0x13,209,0,-245)),{kind:'putt',speed:2.09,vla:0,hla:-2.45});
  assert.equal(Square.decode(packet(0x13,1501,0,0)),null);
});
test('ignore short notifications, bad markers and invalid values',()=>{
  for(const invalid of [packet(0x37),packet(0x37,1000,0,0),packet(0x99,100,0,0),
    packet(0x37,100,0,0,-1,0,0,0),packet(0x37,100,0,0,3500,18100,0,0),
    packet(0x37,11001,0,0,0,0,0,0),packet(0x37,2000,-9001,0,0,0,0,0)]){
    assert.equal(Square.decode(invalid),null);
  }
});
