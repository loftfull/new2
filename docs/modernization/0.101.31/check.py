import onnxruntime as ort,re,numpy as np
v={w:i for i,w in enumerate(open("vocab.txt").read().splitlines())}
def pieces(text):
 t=[2]
 for w in re.findall(r"\w+|[^\w\s]",text):
  i=0;p=[]
  while i<len(w):
   j=len(w)
   while j>i and (x:=("##" if i else "")+w[i:j]) not in v:j-=1
   if j==i:p=[1];break
   p.append(v[x]);i=j
  t.extend(p)
 return np.array([t[:127]+[3]],dtype=np.int64)
opts=ort.SessionOptions()
opts.intra_op_num_threads=2
opts.inter_op_num_threads=1
s=ort.InferenceSession("model_optimized.onnx",opts,providers=["CPUExecutionProvider"])
def emb(q):
 a=pieces(q)
 y=s.run(None,{"input_ids":a,"token_type_ids":a*0,"attention_mask":a*0+1})[0][0,0]
 return y/np.linalg.norm(y)
cases=[('Как сохранить деньги?', 'Способы накопления сбережений и защиты личных финансов'),('Погода у моря', 'Прогноз погоды на побережье и температура воды'),('Как ухаживать за причёской?', 'Уход за волосами после окрашивания'), ('Распознать речь','Транскрипция аудиодорожки ролика'),('Прибыль бизнеса','Рентабельность предприятия и доходы'),('Запечь картошку','Рецепт картофеля в духовке'),('Безопасность паролей','Как защитить свой аккаунт от взлома')]
docs=np.stack([emb(d) for _,d in cases])
for i,(q,d) in enumerate(cases):
 scores=docs@emb(q)
 print(i,q,d,scores.round(3),scores.argmax()==i)
for name,qs in [('lower',[q.lower() for q,d in cases]),('short',[q.replace("Как ","").replace("?","") for q,d in cases])]:
 print(name)
 for i,q in enumerate(qs):
  scores=docs@emb(q)
  print(i,scores.round(3),scores.argmax()==i)
