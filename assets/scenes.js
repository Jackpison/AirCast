// Draws the four pictures of the website: a lake at sunset, a race, northern lights and a beach from above.
//   node scenes.js <folder>
const { chromium } = require('playwright'); const fs = require('fs');
const HEAD = `precision highp float; uniform vec2 R; uniform float I;
float h(vec2 p){p=fract(p*vec2(123.34,456.21));p+=dot(p,p+45.32);return fract(p.x*p.y);}
float n(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*f*(f*(f*6.-15.)+10.);return mix(mix(h(i),h(i+vec2(1,0)),f.x),mix(h(i+vec2(0,1)),h(i+vec2(1,1)),f.x),f.y);}
float fbm(vec2 p){float s=0.,a=.5;for(int i=0;i<8;i++){s+=a*n(p);p=mat2(1.6,1.2,-1.2,1.6)*p;a*=.5;}return s;}
float fb3(vec2 p){float s=0.,a=.5;for(int i=0;i<3;i++){s+=a*n(p);p=mat2(1.6,1.2,-1.2,1.6)*p;a*=.5;}return s;}
float ridge(float x,float s,float r){float v=0.,a=.5,f=1.;for(int i=0;i<7;i++){v+=a*(1.-abs(2.*n(vec2(x*f+s,s*3.1))-1.));f*=2.03;a*=r;}return v;}
float tree(vec2 p,float s){ // a row of spruces, returns coverage
  float c=floor(p.x/s),x=fract(p.x/s)-.5,k=h(vec2(c,s*91.)),H=s*(2.2+2.6*k);x+=(k-.5)*.35;
  float y=p.y/H; if(y<0.)return 1.; if(y>1.)return 0.;
  float w=(1.-y)*.44*(.62+.38*fract(y*7.+k))+.012; w*=.85+.3*n(vec2(p.x*900.,p.y*900.)); return smoothstep(w,w-.06,abs(x));}
`;
const S = {
lake: `
vec3 sky(vec2 p){float y=p.y;vec3 c=mix(vec3(1.,.62,.28),vec3(.96,.32,.33),smoothstep(0.,.22,y));c=mix(c,vec3(.45,.16,.47),smoothstep(.16,.46,y));c=mix(c,vec3(.1,.08,.3),smoothstep(.38,.85,y));
 vec2 s=p-vec2(.16,.085);float d=length(s);c+=vec3(1.,.55,.2)*.55*exp(-d*5.)+vec3(1.,.8,.5)*.5*exp(-d*16.);c=mix(c,vec3(1.,.95,.78),smoothstep(.052,.048,d));
 float cl=fbm(vec2(p.x*1.6+3.,p.y*7.));cl=smoothstep(.47,.78,cl)*smoothstep(.06,.2,y);vec3 lit=mix(vec3(1.,.55,.35),vec3(.75,.25,.45),smoothstep(.15,.5,y));c=mix(c,lit*1.15,cl*.75);return c;}
vec3 land(vec2 p){vec3 c=sky(p);
 for(int i=0;i<5;i++){float f=float(i);float H=.30-.055*f;float sh=ridge(p.x*(.75+f*.42)+f*7.3,f*5.7+2.,.47);float y=H*pow(sh,1.55)*1.25-.012*f;
  if(p.y<y){float t=f/4.;vec3 far=vec3(.80,.36,.42),near=vec3(.07,.04,.13);vec3 m=mix(far,near,pow(t,.75));float sl=ridge(p.x*(.75+f*.42)+f*7.3+.01,f*5.7+2.,.47)-sh;
   float tex=fbm(vec2(p.x*14.,p.y*26.+f*9.));m*=.82+.4*tex;m+=vec3(1.,.5,.25)*clamp(sl*9.,0.,1.)*.30*(1.-t)*smoothstep(y-.07,y,p.y);m=mix(m,vec3(1.,.55,.35),.35*(1.-t)*smoothstep(.10,0.,p.y));c=m;}}
 float tl=.012+.035*fb3(vec2(p.x*2.5,3.));float e=smoothstep(.15,.75,abs(p.x+.05));if(tree(vec2(p.x,p.y-tl*e),.018)>.5&&p.y<.14)c=mix(vec3(.05,.025,.09),c,.06);return c;}
void main(){vec2 p=(gl_FragCoord.xy-.5*R)/R.y;p.y+=.14;vec3 c;
 if(p.y>0.)c=land(p);else{float d=-p.y;float w=(fbm(vec2(p.x*9./(d*3.+.25),22./(d+.05)))-.5);vec2 q=vec2(p.x+w*.10*d*2.+w*.012,d*1.02+w*.06*(d+.05));c=land(vec2(q.x,max(q.y,.001)))*.78;c=mix(c,vec3(.16,.07,.24),.18+.5*d);
  float gl=exp(-pow((p.x-.16)/(.03+d*.28),2.));c+=vec3(1.,.62,.3)*gl*smoothstep(.02,.14,w)*1.3*(1.-d);c+=vec3(1.,.6,.4)*.35*exp(-d*60.);}
 // a canoe
 vec2 b=(p-vec2(-.02,-.145))*1.05;float hull=step(abs(b.x),.105)*step(b.y,.017*pow(abs(b.x)/.105,2.6))*step(-.017*(1.-pow(abs(b.x)/.105,4.)),b.y);
 float man=step(length((b-vec2(.03,.064))*vec2(1.,.9)),.0115)+step(abs(b.x-.03)+.25*max(b.y-.02,0.),.017)*step(0.,b.y)*step(b.y,.052);vec2 d=b-vec2(.045,.03);float pad=step(abs(d.x*.82+d.y*.57),.0016)*step(abs(d.x*.57-d.y*.82),.066);
 vec2 r=vec2(b.x,-.034-b.y);float ref=step(abs(r.x+.004*sin(b.y*900.)),.1)*step(r.y,.017*pow(abs(r.x)/.105,2.6))*step(-.012,r.y);c=mix(c,c*.25,ref*.8);c=mix(c,vec3(.045,.02,.07),clamp(hull+man+pad,0.,1.));
 c+=(h(gl_FragCoord.xy)-.5)*.018;gl_FragColor=vec4(pow(c,vec3(.95)),1);}`,
race: `
void main(){vec2 p=(gl_FragCoord.xy-.5*R)/R.y;p.y+=.06;vec3 c;float hz=.07;
 if(p.y>hz){float y=p.y-hz;c=mix(vec3(1.,.28,.55),vec3(.25,.07,.5),smoothstep(0.,.25,y));c=mix(c,vec3(.03,.03,.16),smoothstep(.15,.6,y));
  vec2 s=p-vec2(0.,hz+.15);float d=length(s);vec3 sun=mix(vec3(1.,.15,.5),vec3(1.,.85,.25),smoothstep(-.15,.2,s.y));float bars=step(.28+.5*smoothstep(.1,-.2,s.y),fract(s.y*26.)+step(.06,s.y));if(d<.2)c=mix(c,sun,smoothstep(.2,.197,d)*bars);c+=vec3(1.,.2,.5)*.35*exp(-max(d-.2,0.)*9.);
  c+=step(.9985,h(floor(gl_FragCoord.xy/3.)))*smoothstep(.2,.4,y)*.8;
  float side=sign(p.x);float ax=abs(p.x);for(int i=0;i<3;i++){float f=float(i);float w=.05+f*.035;float id=floor(ax/w);float hh=(.05+f*.05+.16*h(vec2(id+f*17.,f+side*3.)))*smoothstep(.10+f*.13,.34+f*.2,ax);if(y<hh){vec2 wp=vec2(fract(ax/w)*8.,y*90./(1.+f*.5));float lit=step(.52,h(floor(wp)+id*7.+f*31.+side))*step(.25,fract(wp.x))*step(.4,fract(wp.y));vec3 tint=mix(vec3(.1,.9,1.),vec3(1.,.3,.8),step(.5,h(vec2(id,f+side))));c=mix(vec3(.10,.03,.2)*(1.2-f*.3),tint,lit*(.30+.25*f));c+=tint*.5*smoothstep(.006,0.,hh-y);}}
 }else{float d=hz-p.y;float z=.14/d;float x=(p.x)*z*7.;float curve=0.;x+=curve;float road=smoothstep(1.02,1.,abs(x)/1.6);
  vec3 g=vec3(.05,.015,.13);vec2 gr=abs(fract(vec2(x*1.4,z*3.+.3))-.5);float gl=smoothstep(.5-.03*z-.02,.5,max(gr.x,gr.y));g+=vec3(.15,.75,1.)*gl*exp(-z*.16);g+=vec3(1.,.2,.6)*exp(-d*13.)*.6;
  vec3 a=vec3(.045,.04,.085)*(0.9+.3*n(vec2(x*20.,z*60.)));a+=vec3(1.,.25,.55)*.5*exp(-d*9.)*exp(-x*x*1.2);float ln=smoothstep(.035,.02,abs(abs(x)-.53))*step(.45,fract(z*1.6));a=mix(a,vec3(1.,.95,.9),ln);
  float ed=smoothstep(.1,.0,abs(abs(x)-1.55));a+=mix(vec3(0.,.9,1.),vec3(1.,.15,.6),step(0.,x))*ed*1.5;c=mix(g,a,road);}
 // the car, from behind
 vec2 b=p-vec2(.03,-.30);b*=1.25;vec3 k=c;float X=abs(b.x);
 k=mix(k,k*.12,smoothstep(.3,.18,length(vec2(b.x,(b.y+.105)*5.))));
 float ty=step(abs(X-.163),.032)*step(abs(b.y+.075),.045);if(ty>.5)k=vec3(.02);
 float body=step(X,.205-.25*pow(max(b.y+.0,0.)*2.2,2.)-.1*max(-b.y-.045,0.))*step(-.085,b.y)*step(b.y,.045-.12*X*X);vec3 paint=mix(vec3(.75,.03,.12),vec3(1.,.35,.15),smoothstep(-.06,.05,b.y));paint+=vec3(1.,.6,.5)*.5*smoothstep(.012,0.,abs(b.y-.036+.12*X*X));if(body>.5)k=paint;
 float cab=step(0.04,b.y)*step(b.y,.118-.8*X*X)*step(X,.145-.62*(b.y-.04));if(cab>.5){k=paint*.8;if(X<.125-.66*(b.y-.04)&&b.y>.05&&b.y<.108)k=mix(vec3(.07,.03,.14),vec3(1.,.35,.6),.55*smoothstep(.05,.108,b.y));}
 if(b.y>-.07&&b.y<-.03&&X<.14)k=vec3(.03,.02,.05);
 float tl=step(abs(b.y-.006),.011)*step(.06,X)*step(X,.19);if(tl>.5)k=vec3(1.,.75,.65);k+=vec3(1.,.08,.1)*.55*exp(-26.*length(vec2(max(abs(X-.125)-.06,0.),b.y-.006)));
 float wing=step(abs(b.y-.085),.006)*step(X,.2)+step(abs(X-.15),.006)*step(.04,b.y)*step(b.y,.085);if(wing>.5)k=vec3(.06,.03,.09);
 float ex=exp(-45.*length(vec2(X-.09,b.y+.068)));k+=vec3(.3,.7,1.)*ex*1.6;c=k;
 c*=1.-.25*dot(p*.9,p*.9);c+=(h(gl_FragCoord.xy)-.5)*.02;gl_FragColor=vec4(c,1);}`,
aurora: `
vec3 sky(vec2 p){vec3 c=mix(vec3(.03,.13,.2),vec3(.01,.02,.08),smoothstep(0.,.7,p.y));vec2 g=floor(p*420.);float s=h(g);c+=step(.9972,s)*(.35+.65*h(g+3.))*smoothstep(.55,.0,length(fract(p*420.)-.5))*1.3;
 for(int i=0;i<3;i++){float f=float(i);float x=p.x*(1.1+.3*f)+f*2.7;float base=.16+f*.11+.15*sin(x*2.1+f)+.10*(fb3(vec2(x*2.,f*3.))-.5)*2.;float y=p.y-base;float ray=.45+.55*fb3(vec2(x*26.+6.*sin(x*3.),f*9.+p.y*.8));float a=smoothstep(-.012,.03,y)*exp(-max(y,0.)*(5.5-f))*ray*(.55+.45*sin(x*3.3+f*2.));a=max(a,0.);
  vec3 k=mix(vec3(.15,1.,.55),vec3(.15,.6,1.),smoothstep(.03,.2,y));k=mix(k,vec3(.75,.25,.95),smoothstep(.14,.42,y));c+=k*a*(1.05-.22*f);}return c;}
vec3 land(vec2 p){vec3 c=sky(p);float m=.20*pow(ridge(p.x*1.1+4.,3.,.5),1.7)*1.2;if(p.y<m){float sn=fbm(p*vec2(16.,30.));float sl=ridge(p.x*1.1+4.01,3.,.5)-ridge(p.x*1.1+4.,3.,.5);c=mix(vec3(.05,.12,.19),vec3(.22,.55,.55),smoothstep(.42,.62,sn+sl*14.)*smoothstep(0.,.14,p.y));}
 float e=.02+.05*smoothstep(.2,.9,abs(p.x));if(p.y<.2&&tree(vec2(p.x,p.y-e+.02),.026)>.5)c=vec3(.008,.022,.035);return c;}
void main(){vec2 p=(gl_FragCoord.xy-.5*R)/R.y;p.y+=.20;vec3 c;if(p.y>0.)c=land(p);else{float d=-p.y;float w=fbm(vec2(p.x*7./(d*2.+.3),14./(d+.07)))-.5;c=land(vec2(p.x+w*.05*(d+.1),max(d+w*.05*(d+.06),.001)))*.72;c+=vec3(.1,.6,.5)*.10*exp(-d*9.);}
 // a lit cabin
 vec2 b=p-vec2(.42,.012);b*=1.15;float r=.075-.9*max(abs(b.x)-.0,0.);if(abs(b.x)<.055&&b.y>-.012&&b.y<.036)c=vec3(.05,.03,.025);if(b.y>.030&&b.y<.085-1.0*abs(b.x)&&abs(b.x)<.066)c=mix(vec3(.3,.5,.52),vec3(.04,.05,.07),smoothstep(.0,.006,.085-1.0*abs(b.x)-b.y));
 if(abs(abs(b.x)-.026)<.010&&abs(b.y-.016)<.009)c=vec3(1.,.78,.35);c+=vec3(1.,.55,.15)*.55*exp(-26.*length(b-vec2(0.,.012)));if(p.y<0.)c+=vec3(1.,.55,.2)*.5*exp(-pow(b.x/.03,2.))*exp(p.y*9.)*(.5+.5*n(vec2(3.,p.y*160.)));
 c+=(h(gl_FragCoord.xy)-.5)*.015;gl_FragColor=vec4(pow(c,vec3(.88)),1);}`,
beach: `
float coast(vec2 p){return p.x*.82+p.y*.36+.13*sin(p.y*3.1+.6)+.07*(fbm(p*2.2)-.5)*2.;}
void main(){vec2 p=(gl_FragCoord.xy-.5*R)/R.y;float d=coast(p)+.06;vec3 c;float cau=pow(1.-abs(2.*fbm(p*7.+fbm(p*9.)*1.6)-1.),6.);
 vec3 deep=vec3(.0,.26,.46),mid=vec3(.0,.62,.70),sh=vec3(.45,.90,.84);float r=fbm(p*5.+7.);c=mix(sh,mid,smoothstep(0.,.28,d+(r-.5)*.16));c=mix(c,deep,smoothstep(.22,.9,d+(r-.5)*.3));c+=cau*.20*smoothstep(.9,.05,d);c*=.94+.12*n(p*90.);
 vec3 sand=mix(vec3(.98,.86,.66),vec3(.93,.76,.54),fbm(p*6.));sand*=.93+.14*n(p*260.);vec3 wet=vec3(.78,.62,.45);float ed=.016*(fbm(p*16.)-.5)*3.;
 if(d+ed<0.)c=mix(sand,wet,smoothstep(-.13,-.02,d+ed));
 for(int i=0;i<4;i++){float f=float(i);float at=.012+f*.085+f*f*.014;float w=.02+.008*f;float q=d+ed*(1.+f*.7)+.02*sin(p.y*9.+f*2.);float band=smoothstep(w,0.,abs(q-at));float lace=smoothstep(.35,.62,fbm(p*vec2(34.)+f*5.));c=mix(c,vec3(1.),band*mix(.95,lace,step(.5,f))*(1.-.17*f));float tr=smoothstep(.07,0.,q-at)*step(at,q);c=mix(c,vec3(.93,1.,1.),tr*smoothstep(.52,.66,fbm(p*30.+f*9.))*.55);}
 // umbrellas, towels
 for(int i=0;i<9;i++){float f=float(i);vec2 o=vec2(-.62+.13*mod(f,3.)+.05*h(vec2(f,2.)),-.36+.30*floor(f/3.)+.1*h(vec2(f,5.)));if(coast(o)+.06>-.12)continue;vec2 s=p-o-vec2(.022,-.02);c=mix(c,c*.55,smoothstep(.043,.036,length(s)));
  vec2 t=p-o-vec2(.055,.03);float a=.6*h(vec2(f,8.))-.3;t=mat2(cos(a),sin(a),-sin(a),cos(a))*t;if(abs(t.x)<.015&&abs(t.y)<.036)c=mix(vec3(.95,.3,.25),vec3(.98),step(.5,fract(t.y*40.+f*.3)));
  vec2 u=p-o;float an=atan(u.y,u.x);float seg=step(.5,fract(an/6.2831*4.));vec3 k=mix(vec3(1.),f<3.?vec3(.97,.25,.2):f<6.?vec3(1.,.72,.05):vec3(.05,.45,.75),seg);float l=length(u);if(l<.042)c=k*(.84+.25*dot(normalize(u+1e-4),vec2(-.6,.7))*smoothstep(0.,.042,l)+.1);}
 // a boat with its wake
 vec2 b=p-vec2(.52,.12);float a=.5;b=mat2(cos(a),sin(a),-sin(a),cos(a))*b;float wk=smoothstep(.02+.22*max(-b.x,0.),.0,abs(abs(b.y)-.16*max(-b.x,0.)))*step(b.x,0.)*exp(b.x*4.)*(.4+.6*fbm(p*40.));c=mix(c,vec3(1.),wk*.75);vec2 s=b-vec2(.0,-.012);float hull=step(abs(b.y),.020*(1.-pow(max(b.x,0.)/.06,2.)))*step(-.05,b.x)*step(b.x,.06);if(hull>.5)c=vec3(.99);if(abs(b.y)<.009&&b.x>-.035&&b.x<.015)c=vec3(.16,.25,.35);
 c+=(h(gl_FragCoord.xy)-.5)*.02;gl_FragColor=vec4(c,1);}`};
(async () => { const out = process.argv[2]; const b = await chromium.launch({ args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader'] }); const p = await b.newPage();
  for (const k of (process.argv[3] || Object.keys(S).join()).split(',')) { const W = 1920, H = 1080;
    const u = await p.evaluate(([src, W, H]) => { const c = document.createElement('canvas'); c.width = W; c.height = H; const g = c.getContext('webgl', { preserveDrawingBuffer: true }); const P = g.createProgram();
      for (const [t, s] of [[g.VERTEX_SHADER, 'attribute vec2 a;void main(){gl_Position=vec4(a,0,1);}'], [g.FRAGMENT_SHADER, src]]) { const o = g.createShader(t); g.shaderSource(o, s); g.compileShader(o); if (!g.getShaderParameter(o, g.COMPILE_STATUS)) return g.getShaderInfoLog(o); g.attachShader(P, o); }
      g.linkProgram(P); g.useProgram(P); g.bindBuffer(g.ARRAY_BUFFER, g.createBuffer()); g.bufferData(g.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), g.STATIC_DRAW); g.enableVertexAttribArray(0); g.vertexAttribPointer(0, 2, g.FLOAT, false, 0, 0); g.uniform2f(g.getUniformLocation(P, 'R'), W, H);
      g.enable(g.SCISSOR_TEST); for (let y = 0; y < H; y += 90) { g.scissor(0, y, W, 90); g.drawArrays(g.TRIANGLES, 0, 3); g.finish(); } return c.toDataURL('image/png'); }, [HEAD + S[k], W, H]);
    if (!u.startsWith('data:')) { console.log(k, u); continue; } fs.writeFileSync(`${out}/${k}.png`, Buffer.from(u.split(',')[1], 'base64')); console.log(k, 'ok'); }
  await b.close(); })();
