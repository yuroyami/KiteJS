/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/. */


package io.github.yuroyami.kitejs.api

import kotlin.test.Test

/** Small programs whose answers were checked against V8 (and against ECMA-262 where V8 differs): scopes, targets, grammar and values read. */
class ScopeAndGrammarTest {

    @Test
    fun completionBeforeAJump() = assertAnswers(
        "eval(\"switch(1){case 1: 1; if(0); break; case 2: 2}\")" to "undefined",
        "eval(\"for(;;){1; for(k of []); break}\")" to "undefined",
        "eval(\"do{1; while(0); break}while(1)\")" to "undefined",
        "eval(\"do{1; switch(1){} continue}while(0)\")" to "undefined",
        "eval(\"L:{1; if(0); break L; 2}\")" to "undefined",
        "eval(\"L:{1; if(0); {break L} 2}\")" to "undefined",
        "eval(\"L:{1; {2; break L} 3}\")" to "2",
        "eval(\"L:{try{}finally{switch(0){case 0: 5; case 1: break L}}}\")" to "5",
        "eval(\"try{1}finally{switch(0){case 0: 5; break}}\")" to "1",
        "eval(\"try{1}finally{do{5; break}while(1)}\")" to "1",
        "eval(\"try{1}finally{M:{5; break M}}\")" to "1",
        "eval(\"do{try{9}finally{if(1){6; continue}}}while(0)\")" to "6",
    )

    @Test
    fun blockInACatchClause() = assertAnswers(
        "(function(){ var e = \"o\"; try { throw 1 } catch (e) { let y } return e })()" to "o",
        "(function(){ try { throw 1 } catch (e) { const m = 1 } return typeof e })()" to "undefined",
        "(function(){ var e = \"o\"; try { throw 1 } catch (e) { class C {} } return e })()" to "o",
        "(function(){ var e = \"o\"; try { throw 1 } catch (e) { function f(){ return e } return f() + e } })()" to "2",
        "(function(){ var e = \"o\"; try { throw 1 } catch (e) { function f(){} } return e })()" to "o",
        "var e = \"o\"; try { throw 1 } catch (e) { let y = e } e" to "o",
        "(function(){ var r = [], e = \"o\"; for (var i = 0; i < 3; i++) { try { throw i } catch (e) { let y = e; if (y == 1) continue; r.push(() => y) } finally { r.push(e) } } return r.map(f => typeof f == \"string\" ? f : f()).join() })()" to "0,o,o,2,o",
        "(function(){ var e = \"o\"; try { throw 1 } catch ({ x = 3 }) { let y = x } return e + typeof x })()" to "oundefined",
        "(function(){ let q = 5; try { throw 1 } catch { let q = 6 } return q })()" to "5",
    )

    @Test
    fun sourceOfArrowFunctions() = assertAnswers(
        "String(x=>!x)" to "x=>!x",
        "String(x=>typeof x)" to "x=>typeof x",
        "String(x=>-x)" to "x=>-x",
        "String(x => void 0)" to "x => void 0",
        "String(x=>delete x.y)" to "x=>delete x.y",
        "(v=>this)+\"\"" to "v=>this",
        "(v=>v`a`)+\"\"" to "v=>v`a`",
        "[x=>~x].join()" to "x=>~x",
        "(v=>/a/g)+\"\"" to "v=>/a/g",
        "(v=>`a\${v}b`)+\"\"" to "v=>`a\${v}b`",
        "(v=>({a:1}))+\"\"" to "v=>({a:1})",
        "((v)=>(v) )+\"\"" to "(v)=>(v)",
        "(x=>y=>!y)+\"\"" to "x=>y=>!y",
        "(x=>x++)+\"\"" to "x=>x++",
        "(x=>++x)+\"\"" to "x=>++x",
        "(async x=>await x)+\"\"" to "async x=>await x",
        "(x=>x /* c */)+\"\"" to "x=>x",
        "(x=>[x]\n)+\"\"" to "x=>[x]",
        "(x=>new Date)+\"\"" to "x=>new Date",
        "(x=>x?1:2)+\"\"" to "x=>x?1:2",
        "(()=>{})+\"\"" to "()=>{}",
        "(x=>class{})+\"\"" to "x=>class{}",
        "(x=>\"s\")+\"\"" to "x=>\"s\"",
        "(x=>1)+\"\"" to "x=>1",
        "(x=>null)+\"\"" to "x=>null",
        "(x=>new.target)" to "throws SyntaxError",
    )

    @Test
    fun superInAPattern() = assertAnswers(
        "({__proto__:{}, m(){ [super.x]=[1]; return Object.keys(this) }}).m().join()" to "m,x",
        "({__proto__:{}, m(){ ({q:super.x}={q:1}); return Object.keys(this) }}).m().join()" to "m,x",
        "({__proto__:{}, m(){ [...super.x]=[1]; return Object.keys(this) }}).m().join()" to "m,x",
        "({__proto__:{}, m(){ for(super.x of [1]); return Object.keys(this) }}).m().join()" to "m,x",
        "({__proto__:{}, m(){ for(super[\"y\"] in {a:1}); return this.y }}).m()" to "a",
        "({__proto__:{}, m(){ [super[0] = 4]=[]; return this[0] }}).m()" to "4",
    )

    @Test
    fun directiveAfterAFunction() = assertAnswers(
        "function g(){} \"use strict\"; (function(){return typeof this})()" to "object",
        "(function(){ function g(){} \"use strict\"; return typeof this })()" to "object",
        "(function(){ async function g(){} \"use strict\"; return typeof this })()" to "object",
        "(function(){ /* c */ \"use strict\"; return typeof this })()" to "undefined",
    )

    @Test
    fun patternsInASwitch() = assertAnswers(
        "var r=[]; for (var i=0;i<3;i++) switch(1){case 1: let {x}={x:i}; r.push(()=>x)} r.map(f=>f()).join()" to "0,1,2",
        "(function(){ var r=[]; for (var i=0;i<3;i++) switch(1){case 1: const [x]=[i]; r.push(()=>x)} return r.map(f=>f()).join() + typeof x })()" to "0,1,2undefined",
        "(function(){ let x = 1; switch (1) { case 1: let {x} = {x: 2} } return x })()" to "1",
    )

    @Test
    fun patternNamesAndBlockFunctions() = assertAnswers(
        "(function(){const {x}={x:1};{function x(){}} return typeof x})()" to "number",
        "(function(){let [x]=[1];{function x(){}} return typeof x})()" to "number",
        "(function(){try{throw {x:1}}catch({x}){{function x(){}}} return typeof x})()" to "undefined",
        "try{throw 2}catch(x){let {x}={x:2}}" to "throws SyntaxError",
        "try{throw 2}catch(x){const [x]=[2]}" to "throws SyntaxError",
        "try{throw 2}catch({x}){let {x}={x:2}}" to "throws SyntaxError",
        "try{throw {x:3}}catch({x}){{let {x}={x:2}} x}" to "3",
    )

    @Test
    fun bindingsAreNotDeleted() = assertAnswers(
        "(function(){{let x=2; return (()=>x)()+String(delete x)+x}})()" to "2false2",
        "try { throw {x:4} } catch({x}){ [delete x, x].join() }" to "false,4",
        "try { throw 4 } catch(x){ [delete x, x].join() }" to "false,4",
        "(function(){ var o = {x: 1}; with (o) { return delete x + \"\" + (\"x\" in o) } })()" to "truefalse",
    )

    @Test
    fun aCallAsATarget() = assertAnswers(
        "var n = 0; function q(){ n++ } var r = []; for (var s of [\"q()++\",\"--q()\",\"q()=n+=10\",\"for(q() of [1]);\",\"for(q() in {a:1});\",\"q()+=n+=10\"]) { try { eval(s); r.push(\"no\") } catch (e) { r.push(e.name) } } r.join() + n" to "ReferenceError,ReferenceError,ReferenceError,ReferenceError,ReferenceError,ReferenceError6",
    )

    @Test
    fun strictWritesOnStrings() = assertAnswers(
        "\"use strict\"; new String(\"ab\")[0]=1" to "throws TypeError",
        "new String(\"ab\")[0]=1" to "1",
        "\"use strict\"; new String(\"ab\")[5]=1" to "1",
        "\"use strict\"; (5).x++" to "throws TypeError",
        "\"use strict\"; --(5).x" to "throws TypeError",
        "(5).x++" to "NaN",
        "var t; Object.defineProperty(Number.prototype, \"tt\", { get() { \"use strict\"; return 1 }, set(v) { \"use strict\"; t = typeof this + v } }); (5).tt++; t" to "number2",
        "null.x++" to "throws TypeError",
    )

    @Test
    fun namesAndProto() = assertAnswers(
        "({[\"__proto__\"]: ()=>1})[\"__proto__\"].name" to "__proto__",
        "({__proto__: class{}}).__proto__.name" to "",
        "({__proto__: function(){}}).__proto__.name" to "",
        "({a: class{}}).a.name" to "a",
        "var __proto__ = function(){}; 1" to "1",
        "(function(){ let __proto__ = () => 1; return __proto__.name })()" to "__proto__",
    )

    @Test
    fun receiversOfProxiesAndSuper() = assertAnswers(
        "new Proxy(function(){},{apply(t,r){return typeof r}})()" to "undefined",
        "var p = new Proxy(function(){},{apply(t,r){return typeof r}}); p() + ({p}).p() + p.call(5)" to "undefinedobjectnumber",
        "({m(){\"use strict\"; return super.toString}}).m.call(undefined) === Object.prototype.toString" to "true",
        "({__proto__: { get t() { \"use strict\"; return typeof this }, f() { \"use strict\"; return typeof this } }, m(){\"use strict\"; return super.t + super[\"t\"] + super.f() }}).m.call(5)" to "numbernumbernumber",
        "({__proto__: { get t() { \"use strict\"; return typeof this }, f() { \"use strict\"; return typeof this } }, m(){\"use strict\"; return super.t + super.f() }}).m.call(undefined)" to "undefinedundefined",
        "({m(){\"use strict\"; return super.x = 1}}).m.call(undefined)" to "throws TypeError",
    )

    @Test
    fun grammar() = assertAnswers(
        "function * * g(){}" to "throws SyntaxError",
        "({get d*(){}})" to "throws SyntaxError",
        "({get d e(){}})" to "throws SyntaxError",
        "({d e(){}})" to "throws SyntaxError",
        "x=(a+=1)=>1" to "throws SyntaxError",
        "x={}=>1" to "throws SyntaxError",
        "x=[]=>1" to "throws SyntaxError",
        "try{}finally x" to "throws SyntaxError",
        "try{}finally /* c */ {} 1" to "1",
        "var c, a = {}; for(([a.b]) in c);" to "throws SyntaxError",
        "\"use strict\"; static = 1" to "throws SyntaxError",
        "\"use strict\"; implements;" to "throws SyntaxError",
        "\"use strict\"; interface: 1" to "throws SyntaxError",
        "static = 1" to "1",
        "\"use strict\"; ({static: 1}).static" to "1",
        "(async function(){ var async; for await(async of []); }), 1" to "1",
        "for (async of []);" to "throws SyntaxError",
        "function async(){ return 7 } (async(1,))" to "7",
        "function async(){ return 7 } function f(){} async(f(1,)); (async(f(1,)))" to "7",
        "(async(a,)=>1)(), 2" to "2",
        "((a,)=>a)(3)" to "3",
        "(a,)" to "throws SyntaxError",
        "(function * (){}), (async function * g(){}), 1" to "1",
    )

    @Test
    fun readsThatDoNotHappen() = assertAnswers(
        "var log = []; var it = { [Symbol.iterator]() { var n = 0; return { next() { n++; return { get done() { log.push(\"d\" + n); return n > 3 }, get value() { log.push(\"v\" + n); return n } } } } } }; var [,b] = it; b + log.join()" to "2d1,d2,v2",
        "var log = []; var it = { __proto__: Iterator.prototype, n: 0, next() { var n = ++this.n; return { get done() { return n > 3 }, get value() { log.push(n); return n } } } }; it.drop(2).toArray().join() + \"|\" + log" to "3|3",
        "var log = []; try { 1n >>> { valueOf() { log.push(\"r\"); return 1 } } } catch (e) { log.push(e.name) } log.join()" to "r,TypeError",
        "(-5) >>> 28" to "15",
        "({valueOf(){return 8}}) >>> {valueOf(){return 1}}" to "4",
        "\"8\" >>> \"1\"" to "4",
        "1n >>> 1n" to "throws TypeError",
        "1 >>> 1n" to "throws TypeError",
    )

    @Test
    fun argumentsProperties() = assertAnswers(
        "(function(a,b){ Object.defineProperty(arguments, 1, {configurable: false}); arguments[1] = 9; return [delete arguments[1], arguments[1], b].join() })(1,2)" to "false,9,9",
        "(function(a,b){ delete arguments[1]; b = 5; return [arguments[1], 1 in arguments, b].join() })(1,2)" to ",false,5",
        "(function(){ \"use strict\"; Object.defineProperty(arguments, \"callee\", {value: 1}) })()" to "throws TypeError",
        "(function(){ \"use strict\"; return Reflect.defineProperty(arguments, \"callee\", {value: 1}) })()" to "false",
    )

    @Test
    fun storesThatShrink() = assertAnswers(
        "var a=[];for(var i=0;i<100;i++)a.push(i); a.indexOf(5,{valueOf(){a.length=0;return 0}})" to "-1",
        "var a=[];for(var i=0;i<100;i++)a.push(i); a.includes(5,{valueOf(){a.length=0;return 0}})" to "false",
        "var a=[];for(var i=0;i<100;i++)a.push(i); a.includes(undefined,{valueOf(){a.length=0;return 0}})" to "true",
        "var a=[];for(var i=0;i<100;i++)a.push(i); a.lastIndexOf(5,{valueOf(){a.length=0;return 50}})" to "-1",
        "var a=[];for(var i=0;i<100;i++)a.push(i); a.lastIndexOf(5,{valueOf(){a.length=20;return 50}})" to "5",
        "var a=[1,2,3];Object.setPrototypeOf(a,null);Array.prototype.slice.call(a,1).join()" to "2,3",
    )

    @Test
    fun stringObjects() = assertAnswers(
        "(function(){\"use strict\";var s=\"abc\";return delete s[0]})()" to "throws TypeError",
        "(function(){\"use strict\";return delete new String(\"abc\")[1]})()" to "throws TypeError",
        "delete new String(\"abc\")[1]" to "false",
        "(function(){\"use strict\";return delete new String(\"abc\")[7]})()" to "true",
        "Reflect.defineProperty(new String(\"abc\"),\"length\",{value:3})" to "true",
        "Reflect.defineProperty(new String(\"abc\"),\"length\",{value:4})" to "false",
        "Object.defineProperty(new String(\"abc\"),\"length\",{value:3}).length" to "3",
        "Object.defineProperty(new String(\"abc\"),\"length\",{enumerable:true})" to "throws TypeError",
    )

    @Test
    fun iteratorResultsAreOwn() = assertAnswers(
        "Object.defineProperty(Object.prototype, \"value\", {__proto__: null, set(v){ throw 1 }, configurable: true}); Object.defineProperty(Object.prototype, \"done\", {__proto__: null, set(v){ throw 2 }, configurable: true}); var r = []; for (var x of [1,2]) r.push(x); function* g(){ yield 3; return 4 } var i = g(); r.push(i.next().value, i.next().value, i.next().done, g().return(6).value); r.push(new Map([[1,2]]).get(1)); r.join()" to "1,2,3,4,true,6,2",
        "Object.getPrototypeOf(new Map().entries()).next.call([5].values())" to "throws TypeError",
        "Object.getPrototypeOf(new Map().entries()).next.call(new Set([1]).values())" to "throws TypeError",
        "Object.getPrototypeOf([].values()).next.call(Object.getPrototypeOf([].values()))" to "throws TypeError",
        "Object.getPrototypeOf([].values()).next.call([5].values()).value" to "5",
        "Object.getPrototypeOf(\"\"[Symbol.iterator]()).next.call(\"x\"[Symbol.iterator]()).value" to "x",
        "\"ab\".matchAll(/./g).next().value[0]" to "a",
    )

    @Test
    fun whenTheNewPrototypeIsRead() = assertAnswers(
        "var b=new ArrayBuffer(8); var N=function(){}.bind(); Object.defineProperty(N,\"prototype\",{get(){b.transfer(); return {}}}); Reflect.construct(Uint8Array,[b],N).byteLength" to "throws TypeError",
        "var log=[]; var N=function(){}.bind(); Object.defineProperty(N,\"prototype\",{get(){log.push(\"p\")}}); Reflect.construct(Error,[{toString(){log.push(\"m\");return \"x\"}}],N); log.join()" to "p,m",
        "var log=[]; var N=function(){}.bind(); Object.defineProperty(N,\"prototype\",{get(){log.push(\"p\")}}); Reflect.construct(TypeError,[{toString(){log.push(\"m\");return \"x\"}}],N); log.join()" to "p,m",
        "var log=[]; var N=function(){}.bind(); Object.defineProperty(N,\"prototype\",{get(){log.push(\"p\")}}); Reflect.construct(AggregateError,[[],{toString(){log.push(\"m\");return \"x\"}}],N); log.join()" to "p,m",
        "var log=[]; var N=function(){}.bind(); Object.defineProperty(N,\"prototype\",{get(){log.push(\"p\")}}); Reflect.construct(Uint8Array,[{get length(){log.push(\"l\");return 1}}],N); log.join()" to "p,l",
        "class E extends Error {} var e = new E(\"q\"); e.message + (e instanceof E) + Object.prototype.toString.call(e)" to "qtrue[object Error]",
        "class U extends Uint8Array {} new U(2) instanceof U" to "true",
    )

    @Test
    fun nestedBlocksAreAskedOnceForTheirValue() = assertAnswers("var a = 0; " + "{".repeat(60) + "a = 1;" + "}".repeat(60) + " a" to "1")

    @Test
    fun valuesOfAFinallyBlock() = assertAnswers(
        "eval(\"do{try{3}finally{break;break}}while(0)\")" to "undefined",
        "eval(\"do{try{3}finally{break;1;break}}while(0)\")" to "undefined",
        "eval(\"do{try{3}finally{5;{break}}}while(0)\")" to "5",
        "eval(\"do{try{3}finally{5;L:{break}}}while(0)\")" to "5",
        "eval(\"L:{try{3}finally{5;L2:break L;}}\")" to "5",
        "eval(\"L:do{try{3}finally{for(;;){5;{continue L}}}}while(0)\")" to "5",
        "eval(\"do{try{3}finally{switch(0){case 0:5;{continue}}}}while(0)\")" to "5",
        "eval(\"do{try{3}finally{5;if(0)break;}}while(0)\")" to "3",
        "eval(\"do{try{3}finally{5;if(1)break;}}while(0)\")" to "undefined",
        "eval(\"do{try{3}finally{L:{5;if(1)break L;break}}}while(0)\")" to "3",
        "eval(\"do{try{3}finally{L:{5;if(0)break L;break}}}while(0)\")" to "undefined",
        "eval(\"do{try{3}finally{switch(1){case 0:break;case 1:7;break;case 2:continue}}}while(0)\")" to "3",
        "eval(\"do{try{3}finally{switch(2){case 0:break;case 1:7;break;case 2:continue}}}while(0)\")" to "undefined",
        "eval(\"try{3}finally{4;{5}}\")" to "3",
        "eval(\"do{try{3}finally{try{4}finally{if(0)break}}}while(0)\")" to "3",
        "eval(\"do{try{3}finally{try{4}finally{break}}}while(0)\")" to "undefined",
        "eval(\"do{try{3}finally{try{4;break}finally{6}}}while(0)\")" to "4",
        "eval(\"do{try{throw 1}catch(e){8}finally{if(0)break;9}}while(0)\")" to "8",
        "eval(\"for(var i=0;i<3;i++){try{i}finally{if(i==1)continue}}\")" to "2",
        "eval(\"2.5;do{try{3.5}finally{4.5;if(0)break}}while(0)\")" to "3.5",
        "eval(\"L:{try{1}finally{try{2}finally{3;if(0)break L}}}\")" to "1",
    )

    @Test
    fun evalInACatchClause() = assertAnswers(
        "var e=\"o\"; try{throw 1}catch(e){eval(\"var e=2\"); var r=e} [r,e].join()" to "2,o",
        "(function(){try{throw 1}catch(e){eval(\"var e=2\"); var r=e} return [r,e].join()})()" to "2,",
        "try{throw 1}catch(e){eval(\"function e(){}\"); typeof e}" to "number",
        "try{throw 1}catch(e){eval(\"for(var e in {k:1});\"); e}" to "k",
        "try{throw 1}catch(e){with({}){eval(\"var e=3\")} e}" to "3",
        "try{throw 1}catch(e){let y; eval(\"var e=3\"); e}" to "3",
        "try{throw 1}catch([e]){eval(\"var e=3\")}" to "throws TypeError",
        "try{throw [1]}catch([e]){eval(\"var e=3\")}" to "throws SyntaxError",
        "try{throw 1}catch(e){let y; eval(\"var y\")}" to "throws SyntaxError",
        "try{throw function(){return this===globalThis}}catch(e){e()}" to "true",
    )

    @Test
    fun commaAfterAParenthesizedCall() = assertAnswers(
        "var f=x=>x; (f(1),)" to "throws SyntaxError",
        "function f(){} (new f(),)" to "throws SyntaxError",
        "var a={b(){}}; (a.b(),)" to "throws SyntaxError",
        "var f=x=>x; ((f(1),))" to "throws SyntaxError",
        "var f=x=>x; [(f(1),)]" to "throws SyntaxError",
        "var f=x=>x; var x=(f(1),);" to "throws SyntaxError",
        "var f=x=>x; (f(1,))" to "1",
        "var f=x=>x; ((f(1,)))" to "1",
        "var a = async (b,) => b; a.length" to "1",
        "(async (b,c,) => b).length" to "2",
        "((b,) => b).length" to "1",
        "var f=x=>x; (f(1,),)" to "throws SyntaxError",
        "var f=x=>x; (f(1,)) + 1" to "2",
    )
}
