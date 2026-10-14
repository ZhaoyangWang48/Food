package com.yanxu.api.catalogenhancement

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

data class ContentSource(val id:String,val title:String,val url:String,val appliesTo:String,val reviewedAt:String="2026-10-05")
@RestController
@RequestMapping("/api/v1/catalog")
class CatalogSourcesController {
    @GetMapping("/content-sources") fun sources()=listOf(
        ContentSource("temperatures","FoodSafety.gov 熟食安全中心温度","https://www.foodsafety.gov/food-safety-charts/safe-minimum-internal-temperatures","禽肉74°C、蛋类菜71°C、鱼63°C；测温替代仅凭时间或颜色判熟。具体菜谱操作和时间为本项目编写。"),
        ContentSource("hygiene","FoodSafety.gov 清洁、分开、生熟处理与冷藏","https://www.foodsafety.gov/keep-food-safe/4-steps-to-food-safety","生熟器具分开、易腐食物及时冷藏、熟饭再次充分加热。"),
        ContentSource("five-keys","WHO 食品安全五要点","https://www.who.int/europe/news-room/fact-sheets/item/public-health-advice-on-food-safety-during-summer","肉类和汤煲彻底做熟，使用温度计检查；本版薄猪肉按中心70°C以上检查。"),
        ContentSource("wood-ear","市场监管总局：木耳泡发与储存消费提示","https://www.samr.gov.cn/xw/zj/art/2023/art_2f3583581f2c477caeeab0bf74bc6798.html","木耳使用清洁容器与水，泡后及时食用，需过夜则冷藏；异常黏软或异味弃用，不能靠加热补救。"),
        ContentSource("beijing-prices","北京市发展改革委公开食品价格查询","https://project.fgw.beijing.gov.cn/bmcx/E000005/index.html","页面自身读取公开data.json；价格按地区、渠道、规格和原行情日期保留，不能把批发当零售。"),
        ContentSource("beijing-seasonality","北京市农业农村局2026年7月市场监测","https://nyncj.beijing.gov.cn/nyj/sjfb/clz90/744091278/index.html","首批季节标签仅取经核对的秋季露地或设施供应品种，不使用该报告预测价格替代真实行情。")
    )
}
