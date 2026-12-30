package com.airi.assistant.ui.screens

/**
 * English, Spanish and Chinese text for the Arabic catalog. All 24 slide decks 16 apps, 16 images, 14 games, 12 videos and 12 music tracks.
 * Arabic is the source text in [CreationCatalog].
 * Row: id # title # summary # subject # parts (separated by ;)
 */
internal object CreationCatalogTranslations {
    private val rows = mapOf(
        "en" to """
annual#Annual review#Results against plan and next year's decisions#reviewing the year at [organisation]: results against plan, what changed, and next year's plan#Cover;Summary;Numbers;What worked;What fell short;Next year;Decisions
weekly#Weekly recap#Done, blockers and next steps#on the week of the [team name] team: done, blockers and next week#Cover;Done;Numbers;Blockers;Next
pitch#Investor pitch#Problem, solution, market and ask#pitching [project name] to investors#Cover;Problem;Solution;Market;Revenue model;Team;The ask
plan#Project plan#Goals, phases, risks and budget#on the plan for [project name]#Cover;Goals;Scope;Phases;Risks;Budget;Next step
proposal#Client proposal#The need, the solution and pricing#offering [service name] to a potential client#Cover;Your need;Our solution;How we work;Past work;Pricing
finance#Financial status#Revenue, costs and forecast#on the quarterly finances of [organisation]#Cover;Summary;Revenue;Costs;Comparison;Forecast
onboard#New hire welcome#Who we are, how we work, week one#welcoming new staff to [organisation]#Cover;Who we are;Values;Team;Tools;Your first week
lesson#Interactive lesson#Goal, concept, example and exercise#for a lesson on [topic] for [level] students#Cover;Goal;Concept;Example;Exercise;Takeaway
science#Science experiment#Question, hypothesis, steps and result#on a science experiment about [phenomenon]#Cover;Question;Hypothesis;Materials;Steps;Result
history#History journey#Background, events and impact#about the historical event [event name]#Cover;Background;People;Timeline;Impact;Discussion
thesis#Research defence#Problem, method, findings, advice#defending the research titled [title]#Cover;Problem;Goals;Method;Findings;Recommendations;References
book#Book summary#The big idea and key lessons#summarising the book [book name]#Cover;Author;Idea;Lessons;Quote;How to apply it
workshop#Training workshop#Topics, activities and practice#for a training workshop on [skill]#Cover;Introductions;Topics;Activity;Practice;Feedback
campaign#Ad campaign#Audience, message, channels and budget#on the [season] campaign for [brand name]#Cover;Vision;Audience;Message;Channels;Timeline;Budget
launch#Product launch#What's new, for whom, price and date#for launching [product name]#Cover;Why now;Product;Features;Price;Launch date
social#Content calendar#Content pillars and posting schedule#on a monthly social media plan for [business name]#Cover;Goal;Pillars;Schedule;Examples;Metrics
market#Market study#Size, competitors and opportunity#studying the [sector] market in [city]#Cover;Market;Customers;Competitors;Opportunity;Advice
brand#Brand identity#Story, voice and colours#defining the identity of [brand name]#Cover;Story;Personality;Voice;Colours;Examples
charity#Charity initiative#The need, the plan and how to help#introducing the [initiative name] initiative#Cover;The need;Beneficiaries;Plan;Cost;How to help
impact#Year of impact#What was achieved and who benefited#on the impact of [organisation] this year#Cover;In numbers;Stories;Partners;Challenges;Next
event#Event guide#Sessions, speakers and venue#presenting the [event name] event#Cover;About;Sessions;Speakers;Venue;Sign up
committee#Neighbourhood meeting#Agenda, decisions and tasks#for the [neighbourhood] committee meeting#Cover;Last minutes;Agenda;Proposals;Decisions;Tasks
safety#Safety awareness#Risks, what to do and whom to call#raising awareness about [safety topic]#Cover;Why it matters;Risks;Do;Don't;Contacts
story#Success story#The start, the turn and the lesson#telling the success story of [person or project]#Cover;The start;Challenge;Turning point;Result;Lesson
""",
        "es" to """
annual#Balance anual#Resultados frente al plan y decisiones#que revise el año de [organización]: resultados frente al plan, cambios y plan del próximo año#Portada;Resumen;Cifras;Aciertos;Tropiezos;Próximo año;Decisiones
weekly#Resumen semanal#Lo hecho, bloqueos y siguientes pasos#sobre la semana del equipo [equipo]: logros, bloqueos y próxima semana#Portada;Logros;Cifras;Bloqueos;Siguiente
pitch#Propuesta a inversores#Problema, solución, mercado y petición#para presentar [proyecto] a inversores#Portada;Problema;Solución;Mercado;Ingresos;Equipo;Petición
plan#Plan de proyecto#Objetivos, fases, riesgos y presupuesto#sobre el plan de [proyecto]#Portada;Objetivos;Alcance;Fases;Riesgos;Presupuesto;Siguiente paso
proposal#Propuesta a cliente#Necesidad, solución y precios#para ofrecer [servicio] a un posible cliente#Portada;Su necesidad;Solución;Método;Trabajos previos;Precios
finance#Estado financiero#Ingresos, gastos y previsión#sobre las finanzas trimestrales de [organización]#Portada;Resumen;Ingresos;Gastos;Comparación;Previsión
onboard#Bienvenida a empleados#Quiénes somos y la primera semana#de bienvenida a nuevos empleados de [organización]#Portada;Quiénes somos;Valores;Equipo;Herramientas;Primera semana
lesson#Clase interactiva#Objetivo, concepto, ejemplo y ejercicio#para una clase sobre [tema] con alumnos de [nivel]#Portada;Objetivo;Concepto;Ejemplo;Ejercicio;Conclusión
science#Experimento científico#Pregunta, hipótesis, pasos y resultado#sobre un experimento acerca de [fenómeno]#Portada;Pregunta;Hipótesis;Materiales;Pasos;Resultado
history#Viaje por la historia#Contexto, hechos e impacto#sobre el hecho histórico [nombre]#Portada;Contexto;Personajes;Cronología;Impacto;Debate
thesis#Defensa de tesis#Problema, método, resultados y consejos#para defender la investigación [título]#Portada;Problema;Objetivos;Método;Resultados;Recomendaciones;Referencias
book#Resumen de libro#La gran idea y las lecciones#que resuma el libro [título]#Portada;Autor;Idea;Lecciones;Cita;Cómo aplicarlo
workshop#Taller formativo#Temas, actividades y práctica#para un taller sobre [habilidad]#Portada;Presentaciones;Temas;Actividad;Práctica;Evaluación
campaign#Campaña publicitaria#Público, mensaje, canales y presupuesto#sobre la campaña de [temporada] de [marca]#Portada;Visión;Público;Mensaje;Canales;Calendario;Presupuesto
launch#Lanzamiento de producto#Novedad, público, precio y fecha#para lanzar [producto]#Portada;Por qué ahora;Producto;Ventajas;Precio;Fecha
social#Calendario de contenidos#Pilares y calendario de publicación#sobre el plan mensual de redes de [negocio]#Portada;Objetivo;Pilares;Calendario;Ejemplos;Métricas
market#Estudio de mercado#Tamaño, competidores y oportunidad#que estudie el mercado de [sector] en [ciudad]#Portada;Mercado;Clientes;Competidores;Oportunidad;Recomendación
brand#Identidad de marca#Historia, voz y colores#que defina la identidad de [marca]#Portada;Historia;Personalidad;Voz;Colores;Ejemplos
charity#Iniciativa solidaria#La necesidad, el plan y cómo ayudar#que dé a conocer la iniciativa [nombre]#Portada;Necesidad;Beneficiarios;Plan;Coste;Cómo ayudar
impact#Impacto del año#Logros y beneficiarios#sobre el impacto anual de [organización]#Portada;En cifras;Historias;Aliados;Retos;Futuro
event#Guía de evento#Sesiones, ponentes y lugar#para presentar el evento [nombre]#Portada;El evento;Sesiones;Ponentes;Lugar;Inscripción
committee#Reunión vecinal#Puntos, decisiones y tareas#para la reunión del comité de [barrio]#Portada;Acta anterior;Puntos;Propuestas;Decisiones;Tareas
safety#Seguridad y prevención#Riesgos, qué hacer y a quién llamar#de concienciación sobre [tema]#Portada;Importancia;Riesgos;Hacer;Evitar;Contactos
story#Caso de éxito#El inicio, el giro y la lección#que cuente la historia de éxito de [nombre]#Portada;Inicio;Reto;Giro;Resultado;Lección
""",
        "zh" to """
annual#年度回顾#成果与计划对比及明年决定#回顾[单位]全年成果与明年规划#封面;摘要;数据;亮点;不足;明年规划;决定事项
weekly#每周总结#完成事项、阻碍与下一步#总结[团队]本周进展与下周安排#封面;已完成;数据;阻碍;下一步
pitch#融资路演#问题、方案、市场与融资额#向投资人介绍[项目名称]#封面;问题;方案;市场;盈利模式;团队;融资需求
plan#项目计划#目标、阶段、风险与预算#关于[项目名称]项目规划#封面;目标;范围;阶段;风险;预算;下一步
proposal#客户提案#需求、方案与报价#向潜在客户介绍[服务名称]#封面;您的需求;我们的方案;合作方式;过往案例;报价
finance#财务状况#收入、支出与预测#关于[单位]季度财务#封面;摘要;收入;支出;对比;预测
onboard#新员工入职#我们是谁、如何工作、第一周#欢迎[单位]新员工#封面;我们是谁;价值观;团队;工具;第一周
lesson#互动课堂#目标、概念、示例与练习#面向[年级]讲解[课题]#封面;目标;概念;示例;练习;小结
science#科学实验#问题、假设、步骤与结果#关于[现象]的实验#封面;问题;假设;材料;步骤;结果
history#历史之旅#背景、事件与影响#关于历史事件[事件名称]#封面;背景;人物;时间线;影响;讨论
thesis#论文答辩#问题、方法、结果与建议#用于答辩研究[题目]#封面;问题;目标;方法;结果;建议;参考文献
book#读书笔记#核心观点与主要启发#总结书籍[书名]#封面;作者;观点;启发;金句;如何应用
workshop#培训工作坊#主题、活动与实践#用于[技能]培训#封面;相互认识;主题;活动;实践;评估
campaign#广告活动#受众、信息、渠道与预算#关于[品牌名称]的[季节]推广#封面;愿景;受众;核心信息;渠道;时间表;预算
launch#产品发布#新品亮点、对象、价格与时间#用于发布[产品名称]#封面;为何是现在;产品;功能;价格;发布时间
social#内容日历#内容支柱与发布排期#关于[业务名称]每月社交媒体规划#封面;目标;内容支柱;排期;示例;指标
market#市场调研#规模、竞争对手与机会#分析[城市]的[行业]市场#封面;市场;客户;竞争对手;机会;建议
brand#品牌形象#故事、语调与色彩#介绍[品牌名称]的品牌定位#封面;故事;个性;语调;色彩;示例
charity#公益行动#需求、计划与参与方式#介绍[行动名称]公益行动#封面;需求;受益者;计划;成本;如何参与
impact#年度影响力#成果与受益人群#关于[单位]本年度影响力#封面;数据;故事;伙伴;挑战;展望
event#活动指南#议程、嘉宾与场地#介绍[活动名称]#封面;活动简介;议程;嘉宾;场地;报名
committee#社区会议#议题、决定与任务#用于[社区名称]委员会会议#封面;上次纪要;议题;提议;决定;任务
safety#安全宣传#风险、应对与联系方式#宣传[安全主题]知识#封面;重要性;风险;应该做;不要做;联系方式
story#成功故事#起点、转折与启示#讲述[人物或项目]的成功经历#封面;起点;挑战;转折;结果;启示
""",
    )

    private fun prompt(language: String, subject: String) = when (language) {
        "es" -> "Crea una presentación $subject"
        "zh" -> "制作一个${subject}的演示文稿"
        else -> "Create a presentation $subject"
    }

    private val appRows = mapOf(
        "en" to """
habits#Habit tracker#Daily check and streak#to track daily habits#Habit list;Daily check;Streak days
focus#Focus timer#Work and break sessions#for a focus timer with work and break sessions#Timer;Adjustable length;Session count
meeting#Meeting notebook#Minutes and tasks per meeting#to record meeting minutes#Meeting list;Items;Action items
shopping#Shopping list#Items, quantities and total#for a shopping list#Items;Quantity;Cross off bought
debts#Debt ledger#Owed to you and by you#for a shop debt ledger#Customers;Amounts;Part payments
stock#Shop inventory#Quantities and low-stock alert#to count the stock of a small shop#Items;Quantity;Low-stock alert
invoice#Quick invoice#Items, total and text sharing#to issue a quick customer invoice#Invoice lines;Total;Share as text
bookings#Appointment booking#Today's bookings and status#to book customer appointments#Name;Time;Status
orders#Restaurant orders#Open and completed orders#to record orders in a small restaurant#Order;Table;Status
flashcards#Flashcards#Question, answer and review#for study flashcards#Add card;Flip card;To review
grades#Gradebook#Students, grades and average#for a student gradebook#Students;Grades;Average
quran#Memorisation plan#Memorised and to review#to follow Quran memorisation and review#Surahs;Progress;Review date
words#Vocabulary book#Word, meaning and short quiz#for a new-language vocabulary book#Word;Meaning;Short quiz
water#Water intake#Daily glass counter#to count daily glasses of water#Add glass button;Today's count;Week log
bills#Bill reminders#What is due soon#to remember bill due dates#Bill;Amount;Due date
trip#Packing list#A checklist that forgets nothing#for a travel packing list#Sections;Packed mark;Saved lists
""",
        "es" to """
habits#Hábitos#Marca diaria y racha#para seguir hábitos diarios#Lista de hábitos;Marca diaria;Días seguidos
focus#Temporizador de enfoque#Sesiones de trabajo y descanso#de temporizador con sesiones de trabajo y descanso#Temporizador;Duración ajustable;Sesiones
meeting#Libreta de reuniones#Actas y tareas#para anotar actas de reuniones#Reuniones;Puntos;Tareas
shopping#Lista de compras#Artículos, cantidades y total#para la lista de compras#Artículos;Cantidad;Tachar comprados
debts#Cuaderno de deudas#Lo que deben y debes#para las deudas de una tienda#Clientes;Importes;Pagos parciales
stock#Inventario#Cantidades y aviso de agotado#para el inventario de una tienda pequeña#Artículos;Cantidad;Aviso de stock bajo
invoice#Factura rápida#Conceptos, total y compartir#para emitir facturas rápidas#Conceptos;Total;Compartir texto
bookings#Citas#Citas de hoy y estado#para reservar citas de clientes#Nombre;Hora;Estado
orders#Pedidos de restaurante#Pedidos abiertos y cerrados#para anotar pedidos de un restaurante#Pedido;Mesa;Estado
flashcards#Tarjetas de estudio#Pregunta, respuesta y repaso#de tarjetas para memorizar#Añadir tarjeta;Girar;Por repasar
grades#Registro de notas#Alumnos, notas y media#para las notas de alumnos#Alumnos;Notas;Media
quran#Plan de memorización#Memorizado y por repasar#para seguir la memorización del Corán#Suras;Avance;Repaso
words#Vocabulario#Palabra, significado y test#de vocabulario de un idioma#Palabra;Significado;Test corto
water#Consumo de agua#Contador diario de vasos#para contar vasos de agua#Botón de vaso;Total de hoy;Semana
bills#Vencimientos#Lo que vence pronto#para recordar el pago de facturas#Factura;Importe;Vencimiento
trip#Maleta de viaje#Lista para no olvidar nada#para preparar el equipaje#Secciones;Marca;Listas guardadas
""",
        "zh" to """
habits#习惯打卡#每日打卡与连续天数#记录每日习惯#习惯列表;每日打卡;连续天数
focus#专注计时器#工作与休息时段#带工作和休息时段的专注计时#计时器;可调时长;次数统计
meeting#会议记事本#纪要与任务#记录会议纪要#会议列表;议题;待办任务
shopping#购物清单#物品、数量与合计#管理购物清单#物品;数量;划掉已买
debts#赊账本#应收与应付#记录店铺赊账#客户;金额;部分还款
stock#店铺库存#数量与缺货提醒#盘点小店库存#物品;数量;缺货提醒
invoice#快速开单#明细、合计与分享#为顾客快速开单#明细;合计;文字分享
bookings#预约管理#今日预约与状态#管理顾客预约#姓名;时间;状态
orders#餐厅点单#未完成与已完成订单#记录小餐馆订单#订单;桌号;状态
flashcards#记忆卡片#问答与复习#用于背诵复习#添加卡片;翻面;待复习
grades#成绩册#学生、分数与平均分#管理学生成绩#学生;分数;平均分
quran#背诵计划#已背与待复习#跟踪古兰经背诵#章节;进度;复习时间
words#生词本#单词、释义与小测#学习外语单词#单词;释义;小测
water#喝水记录#每日杯数#统计每天喝水杯数#加一杯按钮;今日杯数;本周记录
bills#账单提醒#即将到期项目#提醒账单到期日#账单;金额;到期日
trip#行李清单#出行不遗漏#整理旅行行李#分类;打包标记;已存清单
""",
    )

    private fun appPrompt(language: String, subject: String) = when (language) {
        "es" -> "Crea una app Android $subject"
        "zh" -> "开发一个${subject}的Android应用"
        else -> "Create an Android app $subject"
    }

    private val imageRows = mapOf(
        "en" to """
product#Product shot#Clean background, soft light#of [product name] on a clean background with soft light#Front angle;Light shadow;Room for text
sale#Sale poster#A bold offer poster#of a sale poster for [store name]#Big headline;Bold colours;Price space
food#Tasty dish#A close-up for the menu#of a close-up of [dish name]#Warm light;Wood background;Shallow depth
cover#Page cover#For social profiles#of a wide social cover for [business name]#Landscape;Consistent identity;Logo space
logo#Simple logo#A clean scalable mark#of a simple logo for [business name]#Flat shape;Two colours;White background
mascot#Brand mascot#A friendly original character#of an original cartoon mascot for [business name]#Friendly face;Brand colours;Cut-out look
icons#Line icons#A consistent set#of a line icon set about [field]#Even weight;Six symbols;Light background
card#Business card#An elegant card front#of a business card concept for [name]#Landscape;Little text;One accent
eid#Greeting card#Eid or a happy occasion#of a greeting card for [occasion]#Calm ornament;Name space;Warm colours
wedding#Wedding invitation#An elegant frame#of a wedding invitation with an elegant frame#Fine ornament;Details space;Portrait
graduation#Graduation#Celebrating success#of graduation congratulations for [name]#Graduation cap;Festive mood;Name space
nile#Nile scene#Sunset and boats#of a sunset over the Nile with boats and palms#Warm colours;Water reflection;Wide horizon
desert#Desert caravan#Dunes and golden light#of a caravan crossing desert dunes at sunset#Long shadows;Golden light;Wide view
watercolor#Watercolour#Soft translucent colours#in watercolour style of [scene]#Soft edges;Paper texture;Calm colours
isometric#Isometric room#Three-dimensional view#in 3D isometric view of [place]#Small details;Soft light;Plain background
kids#Children's art#A colourful story page#for a children's story about [topic]#Bright colours;Cute characters;Simple background
""",
        "es" to """
product#Foto de producto#Fondo limpio y luz suave#de [producto] sobre fondo limpio con luz suave#Ángulo frontal;Sombra suave;Espacio para texto
sale#Cartel de rebajas#Un anuncio llamativo#de un cartel de rebajas para [tienda]#Titular grande;Colores vivos;Precios
food#Plato apetitoso#Primer plano para la carta#de un primer plano de [plato]#Luz cálida;Fondo de madera;Poca profundidad
cover#Portada de perfil#Para redes sociales#de una portada horizontal para [negocio]#Horizontal;Identidad coherente;Espacio para logo
logo#Logotipo sencillo#Símbolo limpio y escalable#de un logotipo sencillo para [negocio]#Forma plana;Dos colores;Fondo blanco
mascot#Mascota de marca#Personaje original y amable#de una mascota original para [negocio]#Gesto amable;Colores de marca;Fondo limpio
icons#Iconos de línea#Un conjunto coherente#de iconos lineales sobre [sector]#Grosor uniforme;Seis símbolos;Fondo claro
card#Tarjeta de visita#Un anverso elegante#de una tarjeta de visita para [nombre]#Horizontal;Poco texto;Un color destacado
eid#Felicitación#Fiesta u ocasión feliz#de una felicitación por [ocasión]#Adorno sereno;Espacio para nombre;Colores cálidos
wedding#Invitación de boda#Un marco elegante#de una invitación de boda con marco elegante#Adorno fino;Espacio para datos;Vertical
graduation#Graduación#Celebrar el logro#de felicitación de graduación para [nombre]#Birrete;Ambiente festivo;Espacio para nombre
nile#Escena del Nilo#Atardecer y barcas#de un atardecer en el Nilo con barcas y palmeras#Colores cálidos;Reflejo;Horizonte amplio
desert#Caravana del desierto#Dunas y luz dorada#de una caravana entre dunas al atardecer#Sombras largas;Luz dorada;Vista amplia
watercolor#Acuarela#Colores suaves y translúcidos#en acuarela de [escena]#Bordes suaves;Textura de papel;Colores calmados
isometric#Sala isométrica#Vista tridimensional#en 3D isométrico de [lugar]#Detalles pequeños;Luz suave;Fondo liso
kids#Dibujo infantil#Página de cuento a color#para un cuento infantil sobre [tema]#Colores vivos;Personajes tiernos;Fondo simple
""",
        "zh" to """
product#产品摄影#干净背景与柔光#干净背景柔光下[产品名称]#正面角度;淡阴影;文字留白
sale#促销海报#醒目的优惠宣传#[店铺名称]促销海报风格#大标题;鲜明色彩;价格位置
food#美味菜品#菜单特写#[菜名]诱人特写#暖光;木质背景;浅景深
cover#主页封面#用于社交主页#[业务名称]社交主页横版封面#横版;统一形象;标志位置
logo#简约标志#可缩放的干净图形#[业务名称]简约标志#扁平图形;两种颜色;白色背景
mascot#品牌吉祥物#友好的原创角色#代表[业务名称]的原创卡通角色#友好表情;品牌色;简洁背景
icons#线性图标#风格统一的一组#[领域]主题线性图标#线宽一致;六个符号;浅色背景
card#名片#优雅的名片正面#[姓名]名片样式#横版;文字简洁;一个强调色
eid#节日贺卡#节庆祝福#庆祝[节日]贺卡样式#素雅装饰;姓名位置;暖色
wedding#婚礼请柬#精致边框#带精致边框婚礼请柬样式#细腻花纹;信息位置;竖版
graduation#毕业祝贺#庆祝成就#祝贺[姓名]毕业主题#学士帽;喜庆氛围;姓名位置
nile#尼罗河风景#日落与帆船#尼罗河日落帆船与棕榈树#暖色;水面倒影;开阔地平线
desert#沙漠商队#沙丘与金色光线#日落时穿越沙丘的商队#长影;金色光线;广阔视野
watercolor#水彩画#柔和通透色彩#水彩风格[场景]#柔和边缘;纸张纹理;淡雅色彩
isometric#等距房间#立体视角#等距视角三维[地点]#细节丰富;柔光;纯色背景
kids#儿童插图#彩色故事页#关于[主题]儿童故事页#明亮色彩;可爱角色;简单背景
""",
    )

    private fun imagePrompt(language: String, subject: String) = when (language) {
        "es" -> "Crea una imagen $subject"
        "zh" -> "生成一张${subject}的图片"
        else -> "Create an image $subject"
    }

    private val gameRows = mapOf(
        "en" to """
2048#Number merge#Swipe to double#of merging numbers by swiping up to 2048#Touch swipe;Score;Best score
memory#Memory game#Flip and match#of matching memory cards#Levels;Move count;Replay
sudoku#Sudoku#Calm logic#of sudoku with three levels#9×9 board;Error hint;Timer
slide#Sliding tiles#Put them in order#of sliding tiles#4×4 board;Move count;New shuffle
snake#Snake#Eat and grow#of snake with buttons and swipes#Rising speed;Score;Pause
bricks#Brick breaker#Ball and paddle#of breaking bricks with a ball#Touch control;Stages;Lives
catch#Catch the dates#A basket under the palm#of catching falling dates in a basket#Move basket;Faster pace;Score
reflex#Quick reflexes#Tap on the signal#to measure reaction time#Sudden signal;Milliseconds;Best time
math#Maths race#Beat the clock#of a maths race for children#Add, subtract, multiply;Timer;Encouragement
quiz#General quiz#Four choices and a score#of general knowledge questions#Varied questions;Four choices;Review mistakes
capitals#World capitals#Pick the right capital#to learn world capitals#Continents;Streak;Short fact
wordsearch#Word search#Find words in the grid#of finding English words in a letter grid#Categories;Swipe select;Timer
hangman#Guess the word#Letter by letter#of guessing an English word letter by letter#Letter board;Hint;Attempts
anagram#Unscramble#Build the word#of arranging letters into a word#Levels;Hint;Score
""",
        "es" to """
2048#Une números#Desliza para duplicar#de unir números deslizando hasta 2048#Deslizar;Puntos;Récord
memory#Memoria#Voltea y empareja#de memoria con cartas#Niveles;Intentos;Repetir
sudoku#Sudoku#Lógica tranquila#de sudoku con tres niveles#Tablero 9×9;Aviso de error;Reloj
slide#Fichas deslizantes#Ordena las piezas#de fichas deslizantes#Tablero 4×4;Movimientos;Mezclar
snake#Serpiente#Come y crece#de la serpiente con botones y gestos#Velocidad creciente;Puntos;Pausa
bricks#Rompeladrillos#Bola y pala#de romper ladrillos con una bola#Control táctil;Fases;Vidas
catch#Atrapa los dátiles#Cesta bajo la palmera#de atrapar dátiles en una cesta#Mover cesta;Más rápido;Puntos
reflex#Reflejos#Toca al ver la señal#para medir el tiempo de reacción#Señal sorpresa;Milisegundos;Mejor tiempo
math#Carrera de cálculo#Contra el reloj#de cálculo para niños#Sumar, restar, multiplicar;Reloj;Ánimos
quiz#Trivia#Cuatro opciones y puntuación#de preguntas de cultura general#Preguntas variadas;Cuatro opciones;Repasar errores
capitals#Capitales del mundo#Elige la capital#para aprender capitales#Continentes;Racha;Dato breve
wordsearch#Sopa de letras#Busca en la cuadrícula#de sopa de letras en español#Categorías;Deslizar;Reloj
hangman#Adivina la palabra#Letra a letra#de adivinar palabras en español#Letras;Pista;Intentos
anagram#Ordena las letras#Forma la palabra#de ordenar letras para formar palabras#Niveles;Pista;Puntos
""",
        "zh" to """
2048#数字合并#滑动翻倍#滑动合并数字到2048#触摸滑动;得分;最高分
memory#记忆翻牌#翻开配对#卡片配对记忆#关卡;步数;重玩
sudoku#数独#静心推理#三种难度数独#9×9棋盘;错误提示;计时
slide#滑块拼图#排好顺序#滑块排序#4×4棋盘;步数;重新打乱
snake#贪吃蛇#吃掉并变长#支持按键和滑动的贪吃蛇#速度递增;得分;暂停
bricks#打砖块#球与挡板#弹球打砖块#触摸控制;关卡;生命
catch#接椰枣#树下的篮子#用篮子接住落下椰枣#移动篮子;速度加快;得分
reflex#反应力#看到信号就点#测试反应速度#随机信号;毫秒计时;最佳成绩
math#算术竞赛#限时答题#儿童算术比赛#加减乘;计时;鼓励
quiz#知识问答#四选一与得分#常识问答#题目多样;四个选项;错题回顾
capitals#世界首都#选出正确首都#认识各国首都#各大洲;连续得分;小知识
wordsearch#找词游戏#在字阵中查找#在汉字方阵中找成语#分类;滑动选取;计时
hangman#猜成语#逐字猜测#逐字猜成语#字板;提示;次数
anagram#组词成语#排出正确顺序#打乱汉字重组成语#关卡;提示;得分
""",
    )

    private fun gamePrompt(language: String, subject: String) = when (language) {
        "es" -> "Crea un juego $subject"
        "zh" -> "制作一个${subject}的游戏"
        else -> "Create a game $subject"
    }

    private val videoRows = mapOf(
        "en" to """
product#Product ad#A calm orbit around it#short showing [product name] with a calm orbit#Close-up;Circular motion;Clean background
food#Restaurant ad#Steam and detail#short of [dish name] served hot#Top shot;Steam;Warm colours
shop#Shop opening#A welcoming front#for the opening of [shop name]#Through the door;Shelves;Light crowd
reveal#Teaser reveal#Light slowly unveils it#teaser revealing [product name] from darkness#Gradual light;Slow pace;Final shot
sea#Sea waves#A calm loop#of sea waves at dawn#Slow motion;Still horizon;Cool colours
nile#Along the Nile#Palms, water and a boat#of a boat crossing the Nile among palms#Wide shot;Reflection;Sunset light
rain#First rain#Drops on the ground#of the first raindrops on dry ground#Close-up;Slow motion;Ambient sound
farm#Farm harvest#Work in morning light#of a morning harvest on a farm#Working hands;Crops;Soft light
city#City at night#Lights and movement#of a city at night with street lights#Aerial shot;Light trails;Calm pace
study#Study corner#A cosy focus loop#of a quiet study corner in lamplight#Seamless loop;Warm details;Fixed camera
journey#Road trip#Views from a window#of a road trip seen from a car window#Passing scenery;Side motion;Sunset
invite#Animated invitation#Ornament unfolding#of an animated invitation for [occasion]#Unfolding ornament;Name space;Still ending
""",
        "es" to """
product#Anuncio de producto#Giro suave alrededor#corto que muestre [producto] con un giro suave#Primer plano;Giro;Fondo limpio
food#Anuncio de restaurante#Vapor y detalle#corto de [plato] servido caliente#Vista cenital;Vapor;Colores cálidos
shop#Inauguración#Fachada acogedora#para la apertura de [tienda]#Entrada;Estantes;Algo de gente
reveal#Adelanto#La luz lo descubre#de intriga que revele [producto] en la oscuridad#Luz gradual;Ritmo lento;Plano final
sea#Olas del mar#Bucle sereno#de olas al amanecer#Cámara lenta;Horizonte fijo;Colores fríos
nile#Orilla del Nilo#Palmeras, agua y barca#de una barca cruzando el Nilo#Plano amplio;Reflejo;Luz de ocaso
rain#Primera lluvia#Gotas sobre la tierra#de las primeras gotas en tierra seca#Primer plano;Cámara lenta;Sonido ambiente
farm#Cosecha#Trabajo al amanecer#de una cosecha por la mañana#Manos;Frutos;Luz suave
city#Ciudad de noche#Luces y movimiento#de una ciudad nocturna#Vista aérea;Estelas de luz;Ritmo calmado
study#Rincón de estudio#Bucle para concentrarse#de un rincón de estudio con lámpara#Bucle continuo;Detalles cálidos;Cámara fija
journey#Viaje por carretera#Vistas desde la ventana#de un viaje visto desde el coche#Paisajes;Movimiento lateral;Ocaso
invite#Invitación animada#Adornos que se abren#de invitación animada para [ocasión]#Adorno;Espacio para nombre;Final fijo
""",
        "zh" to """
product#产品广告#环绕展示#缓慢环绕展示[产品名称]的短片#特写;环绕运镜;干净背景
food#餐厅广告#热气与细节#[菜名]热腾腾上桌#俯拍;热气;暖色
shop#开业宣传#热情的门面#[店铺名称]开业#进门视角;货架;少量顾客
reveal#悬念揭晓#灯光渐显产品#[产品名称]从黑暗中亮相#渐亮灯光;慢节奏;定格结尾
sea#海浪#舒缓循环#黎明时分海浪#慢动作;固定地平线;冷色调
nile#尼罗河畔#棕榈、流水与小船#小船穿过尼罗河棕榈岸#全景;倒影;落日光
rain#第一场雨#雨点落地#最初雨滴落在干土上#特写;慢动作;环境声
farm#农场丰收#晨光中劳作#清晨农场收割#劳作双手;农作物;柔光
city#城市夜景#灯光与车流#夜晚城市街灯#航拍;光轨;舒缓节奏
study#学习角落#助专注循环画面#台灯下安静书桌#无缝循环;温暖细节;固定镜头
journey#公路旅行#车窗风景#从车窗看公路旅途#连续风景;横向移动;日落
invite#动态请柬#花纹展开#用于[场合]邀请#花纹展开;姓名位置;定格结尾
""",
    )

    private fun videoPrompt(language: String, subject: String) = when (language) {
        "es" -> "Crea un video $subject"
        "zh" -> "生成一段${subject}的视频"
        else -> "Create a video $subject"
    }

    private val musicRows = mapOf(
        "en" to """
study#For studying#Calm, no vocals#calm for studying with no vocals#Slow beat;Light piano;Gentle loop
work#Deep focus#Soft layers#for focus while working#Long pads;No surprises;Steady beat
sleep#Relaxation#Nature and melody#for relaxing with nature sounds#Running water;Soft strings;Fade out
morning#Calm morning#A gentle start#for a calm hopeful morning#Oud;Light beat;Warm mood
ad#Ad jingle#Short and catchy#short jingle for [product name]#Fifteen seconds;Clear tune;Signature ending
intro#Podcast intro#A short opener#for the intro of [podcast name] podcast#Strong start;Ten seconds;Fade under voice
corporate#Corporate theme#For your introduction#introducing [company name]#Medium tempo;Confident;No vocals
documentary#Documentary#Depth and story#for a documentary about [topic]#Gradual build;Strings;Storytelling
celebrate#Celebration#Upbeat rhythm#upbeat to celebrate success#Drums;Claps;Clear peak
wedding#Wedding entrance#For occasions#gentle for the couple's entrance#Strings;Light drums;Soft rise
eid#Eid joy#Festive mood#with a joyful Eid mood#Frame drums;Eastern melody;Family spirit
sport#Workout energy#Power to train#energetic for a workout#Fast beat;Deep bass;Driving loop
""",
        "es" to """
study#Para estudiar#Tranquila, sin voz#tranquila para estudiar sin voz#Ritmo lento;Piano suave;Bucle amable
work#Concentración#Capas suaves#para concentrarse trabajando#Capas largas;Sin sobresaltos;Ritmo estable
sleep#Relajación#Naturaleza y melodía#para relajarse con sonidos naturales#Agua;Cuerdas suaves;Desvanecido
morning#Mañana serena#Un inicio amable#para una mañana serena y optimista#Laúd;Ritmo ligero;Tono cálido
ad#Sintonía publicitaria#Corta y pegadiza#corta para anunciar [producto]#Quince segundos;Melodía clara;Cierre propio
intro#Intro de pódcast#Apertura breve#para la intro del pódcast [nombre]#Inicio fuerte;Diez segundos;Fundido
corporate#Tema corporativo#Para presentarte#para presentar la empresa [nombre]#Tempo medio;Seguridad;Sin voz
documentary#Documental#Hondura y relato#para un documental sobre [tema]#Crescendo;Cuerdas;Narrativa
celebrate#Celebración#Ritmo alegre#alegre para celebrar un logro#Tambores;Palmas;Clímax
wedding#Entrada nupcial#Para ocasiones#suave para la entrada de los novios#Cuerdas;Percusión suave;Ascenso
eid#Alegría del Eid#Ambiente festivo#con la alegría del Eid#Panderos;Melodía oriental;Familia
sport#Energía deportiva#Fuerza para entrenar#enérgica para entrenar#Ritmo rápido;Bajo potente;Bucle motivador
""",
        "zh" to """
study#学习陪伴#安静无人声#适合学习的无人声舒缓#慢节奏;轻钢琴;舒适循环
work#深度专注#柔和层次#适合工作专注#长音铺底;平稳无突变;稳定节拍
sleep#放松#自然声与旋律#带自然声的放松#流水声;柔和弦乐;渐弱
morning#宁静清晨#温柔开启一天#宁静乐观的清晨#乌德琴;轻节拍;温暖情绪
ad#广告旋律#简短好记#[产品名称]广告短#十五秒;旋律清晰;标志结尾
intro#播客片头#简短开场#[播客名称]播客片头#有力开头;十秒;淡出接人声
corporate#企业主题#配合公司介绍#介绍[公司名称]#中速;自信;无人声
documentary#纪录片配乐#深度与叙事#关于[主题]纪录片#层层推进;弦乐;叙事感
celebrate#庆祝#欢快节奏#庆祝成功的欢快#鼓点;掌声;明显高潮
wedding#婚礼入场#喜庆场合#新人入场舒缓#弦乐;轻手鼓;渐进
eid#开斋节喜悦#节日气氛#洋溢开斋节气氛#手鼓;东方旋律;阖家欢乐
sport#运动激情#训练动力#健身训练动感#快节奏;强劲低音;激励循环
""",
    )

    private fun musicPrompt(language: String, subject: String) = when (language) {
        "es" -> "Crea música $subject"
        "zh" -> "创作一段${subject}的音乐"
        else -> "Create a music track $subject"
    }

    /** Arabic category to its English, Spanish and Chinese names. */
    private val categories = mapOf(
        "أعمال" to listOf("Business", "Negocios", "商务"),
        "تعليم" to listOf("Education", "Educación", "教育"),
        "تسويق" to listOf("Marketing", "Marketing", "营销"),
        "مجتمع" to listOf("Community", "Comunidad", "社区"),
        "إنتاجية" to listOf("Productivity", "Productividad", "效率"),
        "أعمال صغيرة" to listOf("Small business", "Pequeños negocios", "小生意"),
        "حياة يومية" to listOf("Daily life", "Vida diaria", "日常生活"),
        "ألغاز" to listOf("Puzzles", "Puzles", "益智"),
        "كلمات" to listOf("Words", "Palabras", "文字"),
        "حركة" to listOf("Action", "Acción", "动作"),
        "تعليمية" to listOf("Learning", "Educativos", "学习"),
        "هوية" to listOf("Branding", "Identidad", "品牌标识"),
        "مناسبات" to listOf("Occasions", "Celebraciones", "节庆"),
        "فن" to listOf("Art", "Arte", "艺术"),
        "إعلانات" to listOf("Ads", "Anuncios", "广告"),
        "طبيعة" to listOf("Nature", "Naturaleza", "自然"),
        "سرد" to listOf("Storytelling", "Relatos", "叙事"),
        "تركيز" to listOf("Focus", "Concentración", "专注"),
        "احتفال" to listOf("Celebration", "Celebración", "庆祝"),
    )

    private val categoryLanguages = listOf("en", "es", "zh")

    /** The template in [language], or unchanged when there is no translation yet. */
    fun localize(template: CreationTemplate, language: String): CreationTemplate {
        // Ids repeat across modes ("slides_story", "image_story"): the mode picks the table.
        val (table, compose) = when (template.id.substringBefore('_')) {
            "slides" -> rows to ::prompt
            "app" -> appRows to ::appPrompt
            "image" -> imageRows to ::imagePrompt
            "game" -> gameRows to ::gamePrompt
            "video" -> videoRows to ::videoPrompt
            "music" -> musicRows to ::musicPrompt
            else -> return template
        }
        val key = template.id.substringAfter('_')
        val row = table[language]?.lineSequence()?.firstOrNull { it.substringBefore('#') == key }?.split('#')
            ?: return template
        return template.copy(
            title = row[1], summary = row[2], prompt = compose(language, row[3]), parts = row[4].split(';'),
            category = categories[template.category]?.getOrNull(categoryLanguages.indexOf(language)) ?: template.category,
        )
    }
}
