package com.airi.assistant.ui.screens

/**
 * Website templates in English, Spanish and Chinese. All 36.
 * Row: Arabic name (the id) # name # tagline # heading:item,item # ...
 * Arabic is the source text in [WebTemplates].
 */
internal object WebTemplateTranslations {
    data class Words(
        val contact: String, val price: String, val short: String, val service: String, val step: String,
        val details: String, val phoneNote: String, val brief: String, val comma: String, val phone: String,
        val hint: String,
    )

    fun words(language: String, layout: TemplateLayout): Words = when (language) {
        "en" -> Words("Contact on WhatsApp", "Price", "Short description", "Explain the service in one line",
            "What happens in this step", "Add details here", "Add your number after wa.me/ with country code",
            "%s, with sections: %s; the first is %s; main colour %s", ", ", "; WhatsApp number +%s",
            listOf("a priced list", "a card grid", "numbered services", "sequential steps")[layout.ordinal])
        "es" -> Words("Contactar por WhatsApp", "Precio", "Descripción breve", "Explica el servicio en una línea",
            "Qué ocurre en este paso", "Escribe los detalles", "Pon tu número tras wa.me/ con prefijo",
            "%s, con secciones: %s; la primera es %s; color principal %s", ", ", "; número de WhatsApp +%s",
            listOf("una lista con precios", "una cuadrícula de tarjetas", "servicios numerados", "pasos en orden")[layout.ordinal])
        "zh" -> Words("通过 WhatsApp 联系", "价格", "简短说明", "一句话介绍服务", "这一步会做什么", "在此填写详情",
            "在 wa.me/ 后填写带国家区号的号码", "%s，栏目：%s，首个栏目为%s，主色 %s", "、", "，WhatsApp 号码 +%s",
            listOf("价目列表", "卡片网格", "编号服务", "分步流程")[layout.ordinal])
        else -> Words("تواصل عبر واتساب", "السعر", "وصف قصير", "اشرح الخدمة في سطر واحد",
            "ماذا يحدث في هذه الخطوة", "اكتب التفاصيل هنا", "ضع رقمك بعد wa.me/ بالصيغة الدولية",
            "%s، بأقسام: %s، وقسمه الأول %s، ولونه الأساسي %s", "، ", "، ورقم واتساب +%s", layout.hint)
    }

    private val rows = mapOf(
        "en" to """
متجر صغير#Small shop#Order what you love, delivered#Products:First product,Second product,Third product#How to order:Choose,Message us,Receive
مقهى#Cafe#Coffee made without hurry#Menu:Arabic coffee,Latte,Dessert of the day#Visit us:Address,Opening hours
مطعم#Restaurant#Fresh home-style dishes#Dishes:Dish of the day,Grills,Starters#Booking:Guests,Time
عيادة#Clinic#Calm care, clear appointments#Services:Check-up,Follow-up,Tests#Appointments:Working days,Booking
معرض أعمال#Portfolio#Work that speaks for me#Projects:First project,Second project,Third project#About:Experience,Tools
دورة تدريبية#Training course#Learn step by step#Modules:Basics,Practice,Project#Enrolment:Duration,Fees
صفحة هبوط#Landing page#One product, one clear message#Benefits:Fast,Simple,Reliable#FAQ:How to start,Price
صالون#Salon#Your look, at your time#Services:Haircut,Care,Occasions#Booking:Pick a service,Pick a time
مكتب محاماة#Law office#Clear, confidential advice#Practice areas:Contracts,Companies,Family#Contact:Request advice
فعالية#Event#A date that brings us together#Programme:Opening,Sessions,Closing#Attend:Venue,Registration
جمعية خيرية#Charity#Small acts that grow with you#Initiatives:Education,Health,Relief#Join us:Volunteer,Support
عقارات#Real estate#Find your place#Listings:Flat,House,Office#Viewing:Area,Budget
مخبز#Bakery#Fresh bread every morning#Baked goods:Bread,Pies,Pastries#Orders:Occasions,Delivery
متجر عطور#Perfume shop#A scent like you#Collection:Oriental,Floral,Woody#How to order:Choose,Message us,Receive
أزياء#Fashion#Pieces that suit you#New in:Men,Women,Kids#Sizes:Size guide,Exchange
إلكترونيات#Electronics#Genuine devices with warranty#In stock:Phones,Accessories,Chargers#Warranty:Period,Terms
حلويات#Sweets#Sweetness for every occasion#Selection:Basbousa,Kunafa,Cookies#Occasions:Pre-order
محل زهور#Flower shop#A bouquet that says it#Bouquets:Congratulations,Thanks,Wedding#Delivery:Areas,Times
أسرة منتجة#Home producer#From our kitchen to your home#Our products:Spices,Jam,Pickles#Ordering:Quantity,Pick-up
صيدلية#Pharmacy#Your medicine and honest advice#Our services:Prescriptions,Advice,Delivery#Hours:Address,Opening hours
صيانة منزلية#Home repairs#A technician on time#Services:Electrical,Plumbing,Cooling#How we work:Call,Inspection
ورشة سيارات#Car workshop#Clear checks before repair#Services:Mechanics,Electrics,Bodywork#Booking:Car model,Time
نقل وترحيل#Moving service#We move your things safely#Moving steps:Survey,Packing,Delivery#Coverage:Cities,Prices
خدمة تنظيف#Cleaning service#A clean you can relax in#Packages:Home,Office,Carpets#Booking:Area size,Time
مكتب هندسي#Engineering office#From idea to permit#Our services:Design,Supervision,Permits#Projects:Residential,Commercial
خياطة وتفصيل#Tailoring#The right fit first time#Tailoring:Jalabiya,Dress,School uniform#Appointments:Measuring,Handover
سيرة ذاتية#Resume#My experience in brief#Experience:Latest job,Previous,Volunteering#Skills:Technical,Languages
معلم خصوصي#Private tutor#Lessons to suit each student#Subjects:Maths,Science,Language#Classes:Levels,Times
شركة ناشئة#Startup#An idea for a real problem#What we offer:Problem,Solution,Result#Team:Founders,Join us
مكتب محاسبة#Accounting office#Your numbers in order#Services:Bookkeeping,Tax returns,Audit#Contact:Request a quote
مدونة#Blog#I write about what I know#Articles:Latest,Most read,Series#About me:Who I am
دعوة زفاف#Wedding invitation#Your presence completes our joy#Programme:Welcome,Ceremony,Feast#Venue:Address,Time
روضة أطفال#Kindergarten#We learn and play#Stages:Preschool,Arts,Activities#Enrolment:Ages,Fees
نادي رياضي#Sports club#Fitness starts with one step#Training:Fitness,Swimming,Football#Membership:Monthly,Yearly
مركز تحفيظ#Quran centre#Organised circles for all ages#Circles:Morning,Evening,Online#Enrolment:Level,Times
لجنة الحي#Neighbourhood committee#Neighbours first#Initiatives:Cleaning,Water,Safety#Join us:Meetings,Contribute
""",
        "es" to """
متجر صغير#Tienda pequeña#Pide lo que te gusta#Productos:Primer producto,Segundo producto,Tercer producto#Cómo pedir:Elige,Escríbenos,Recibe
مقهى#Cafetería#Café preparado sin prisa#Carta:Café árabe,Latte,Dulce del día#Visítanos:Dirección,Horario
مطعم#Restaurante#Platos caseros frescos#Platos:Plato del día,Parrilla,Entrantes#Reserva:Personas,Hora
عيادة#Clínica#Atención serena, citas claras#Servicios:Consulta,Seguimiento,Análisis#Citas:Días,Reserva
معرض أعمال#Portafolio#Trabajos que hablan por mí#Proyectos:Primer proyecto,Segundo proyecto,Tercer proyecto#Sobre mí:Experiencia,Herramientas
دورة تدريبية#Curso#Aprende paso a paso#Módulos:Bases,Práctica,Proyecto#Inscripción:Duración,Precio
صفحة هبوط#Página de aterrizaje#Un producto, un mensaje claro#Ventajas:Rápido,Sencillo,Fiable#Preguntas:Cómo empezar,Precio
صالون#Salón#Tu estilo, a tu hora#Servicios:Corte,Cuidado,Eventos#Reserva:Elige servicio,Elige hora
مكتب محاماة#Bufete#Asesoría clara y confidencial#Áreas:Contratos,Empresas,Familia#Contacto:Pedir asesoría
فعالية#Evento#Una cita que nos une#Programa:Apertura,Sesiones,Cierre#Asistencia:Lugar,Registro
جمعية خيرية#Asociación solidaria#Pequeños gestos que crecen#Iniciativas:Educación,Salud,Ayuda#Participa:Voluntariado,Apoyo
عقارات#Inmobiliaria#Encuentra tu lugar#Ofertas:Piso,Casa,Oficina#Visita:Zona,Presupuesto
مخبز#Panadería#Pan fresco cada mañana#Horneados:Pan,Empanadas,Bollería#Encargos:Eventos,Entrega
متجر عطور#Perfumería#Un aroma como tú#Colección:Oriental,Floral,Amaderado#Cómo pedir:Elige,Escríbenos,Recibe
أزياء#Moda#Prendas para ti#Novedades:Hombre,Mujer,Niños#Tallas:Guía,Cambios
إلكترونيات#Electrónica#Equipos originales con garantía#Catálogo:Teléfonos,Accesorios,Cargadores#Garantía:Plazo,Condiciones
حلويات#Dulcería#Dulzura para cada ocasión#Surtido:Basbousa,Kunafa,Galletas#Eventos:Reserva previa
محل زهور#Floristería#Un ramo que lo dice todo#Ramos:Felicitación,Gracias,Boda#Entrega:Zonas,Horarios
أسرة منتجة#Productos caseros#De nuestra cocina a tu casa#Productos:Especias,Mermelada,Encurtidos#Pedidos:Cantidad,Recogida
صيدلية#Farmacia#Tu medicina y consejo honesto#Servicios:Recetas,Consejo,Entrega#Horario:Dirección,Horas
صيانة منزلية#Reparaciones del hogar#Un técnico puntual#Servicios:Electricidad,Fontanería,Climatización#Método:Llamada,Revisión
ورشة سيارات#Taller mecánico#Diagnóstico claro antes de reparar#Servicios:Mecánica,Electricidad,Chapa#Cita:Modelo,Hora
نقل وترحيل#Mudanzas#Tus cosas a salvo#Fases:Visita,Embalaje,Entrega#Cobertura:Ciudades,Precios
خدمة تنظيف#Limpieza#Limpieza que da calma#Planes:Casa,Oficina,Alfombras#Reserva:Superficie,Hora
مكتب هندسي#Estudio de ingeniería#De la idea a la licencia#Servicios:Diseño,Supervisión,Licencias#Proyectos:Residencial,Comercial
خياطة وتفصيل#Sastrería#A medida desde el principio#Confección:Chilaba,Vestido,Uniforme#Citas:Medidas,Entrega
سيرة ذاتية#Currículum#Mi experiencia en breve#Experiencia:Último empleo,Anteriores,Voluntariado#Habilidades:Técnicas,Idiomas
معلم خصوصي#Profesor particular#Clases para cada alumno#Materias:Matemáticas,Ciencias,Idioma#Clases:Niveles,Horas
شركة ناشئة#Empresa emergente#Una idea para un problema real#Oferta:Problema,Solución,Resultado#Equipo:Fundadores,Únete
مكتب محاسبة#Asesoría contable#Tus cuentas en orden#Servicios:Contabilidad,Impuestos,Auditoría#Contacto:Pedir presupuesto
مدونة#Blog#Escribo sobre lo que sé#Artículos:Recientes,Más leídos,Series#Sobre mí:Quién soy
دعوة زفاف#Invitación de boda#Con ustedes la alegría es completa#Programa:Recepción,Ceremonia,Banquete#Lugar:Dirección,Hora
روضة أطفال#Guardería#Aprendemos jugando#Etapas:Preescolar,Arte,Actividades#Inscripción:Edades,Cuotas
نادي رياضي#Club deportivo#Ponte en forma paso a paso#Entrenos:Fitness,Natación,Fútbol#Cuota:Mensual,Anual
مركز تحفيظ#Centro coránico#Círculos para todas las edades#Círculos:Mañana,Tarde,En línea#Inscripción:Nivel,Horarios
لجنة الحي#Comité vecinal#Primero los vecinos#Iniciativas:Limpieza,Agua,Seguridad#Participa:Reuniones,Aportación
""",
        "zh" to """
متجر صغير#小商店#喜欢就下单，送到家#商品:商品一,商品二,商品三#下单方式:挑选,联系我们,收货
مقهى#咖啡馆#慢慢冲煮的咖啡#菜单:阿拉伯咖啡,拿铁,今日甜点#欢迎光临:地址,营业时间
مطعم#餐厅#新鲜家常菜#菜品:今日菜,烧烤,前菜#订座:人数,时间
عيادة#诊所#安心诊疗，预约清晰#服务:问诊,复诊,检查#预约:出诊日,挂号
معرض أعمال#作品集#用作品说话#项目:项目一,项目二,项目三#关于我:经验,工具
دورة تدريبية#培训课程#一步步学习#单元:基础,练习,实战#报名:时长,费用
صفحة هبوط#落地页#一个产品，一个清晰信息#优势:快速,简单,可靠#常见问题:如何开始,价格
صالون#美发沙龙#按你的时间焕新形象#服务:剪发,护理,场合造型#预约:选择服务,选择时间
مكتب محاماة#律师事务所#清晰保密的咨询#业务领域:合同,公司,家事#联系:申请咨询
فعالية#活动#相聚的日子#议程:开幕,分享,闭幕#参加:地点,报名
جمعية خيرية#慈善组织#小善积成大爱#公益项目:教育,健康,救助#加入我们:志愿,捐助
عقارات#房产中介#找到你的空间#房源:公寓,住宅,办公室#看房:区域,预算
مخبز#面包房#每天清晨新鲜出炉#烘焙品:面包,馅饼,酥点#订购:宴会,配送
متجر عطور#香水店#像你一样的香气#系列:东方调,花香调,木质调#下单方式:挑选,联系我们,收货
أزياء#时装店#合你气质的单品#新品:男装,女装,童装#尺码:尺码表,换货
إلكترونيات#电子产品店#正品保修#在售:手机,配件,充电器#保修:期限,条款
حلويات#甜品店#每个场合的甜蜜#品类:椰奶蛋糕,库纳法,曲奇#宴会:提前预订
محل زهور#花店#花束替你表达#花束:祝贺,感谢,婚礼#配送:区域,时间
أسرة منتجة#家庭手作坊#从我家厨房到您家#我们的产品:香料,果酱,腌菜#订购:数量,取货
صيدلية#药房#安心用药与诚恳建议#服务:处方配药,用药咨询,配送#营业:地址,时间
صيانة منزلية#家居维修#师傅准时上门#服务:电路,水管,空调#流程:来电,检查
ورشة سيارات#汽车修理厂#先检查清楚再维修#服务:机修,电路,钣金#预约:车型,时间
نقل وترحيل#搬家服务#物品安全送达#搬运步骤:勘察,打包,送达#服务范围:城市,价格
خدمة تنظيف#保洁服务#干净让人安心#套餐:住宅,办公室,地毯#预约:面积,时间
مكتب هندسي#工程事务所#从构想到许可#服务:设计,监理,报批#项目:住宅,商业
خياطة وتفصيل#裁缝店#一次就合身#定制:长袍,连衣裙,校服#预约:量体,交付
سيرة ذاتية#个人简历#经历一览#工作经历:最近职位,过往,志愿服务#技能:技术,语言
معلم خصوصي#家庭教师#因材施教#科目:数学,科学,语言#课程:年级,时间
شركة ناشئة#初创公司#解决真实问题的创意#我们的价值:问题,方案,成效#团队:创始人,加入我们
مكتب محاسبة#会计事务所#账目井井有条#服务:记账,报税,审计#联系:索取报价
مدونة#博客#写我所知#文章:最新,热门,系列#关于我:我是谁
دعوة زفاف#婚礼邀请#有您出席喜悦圆满#流程:迎宾,仪式,喜宴#地点:地址,时间
روضة أطفال#幼儿园#边玩边学#阶段:学前,美术,活动#报名:年龄,费用
نادي رياضي#健身俱乐部#健康从第一步开始#训练:体能,游泳,足球#会籍:月卡,年卡
مركز تحفيظ#古兰经学习中心#适合各年龄的小组#班次:上午,晚间,线上#报名:水平,时间
لجنة الحي#社区委员会#邻里优先#行动:清洁,供水,安全#加入:会议,贡献
""",
    )

    /** The template in [language], or unchanged when there is no translation yet. */
    fun localize(template: WebTemplate, language: String): WebTemplate {
        val row = rows[language]?.lineSequence()?.firstOrNull { it.substringBefore('#') == template.id }?.split('#')
            ?: return template
        return template.copy(
            name = row[1], tagline = row[2], language = language,
            sections = row.drop(3).map { it.substringBefore(':') to it.substringAfter(':').split(',') },
        )
    }
}
