
- 接口文档地址： 
```xml
https://open.dingtalk.com/document/development/create-and-deliver-cards
```


- java 接入代码示例生成
```java
package com.aliyun.sample;

import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import com.aliyun.dingtalkcard_1_0.Client;
import com.aliyun.dingtalkcard_1_0.models.CreateAndDeliverHeaders;
import com.aliyun.dingtalkcard_1_0.models.CreateAndDeliverRequest;
import com.aliyun.tea.TeaConverter;
import com.aliyun.tea.TeaException;
import com.aliyun.tea.TeaPair;
import com.aliyun.teaopenapi.models.Config;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;


public class Sample {
private static final String ACCESS_TOKEN = "<可通过 https://open.dingtalk.com/document/orgapp/api-gettoken 获取>";
private static final String USER_ID = "<可通过 https://open.dingtalk.com/document/orgapp/query-users-by-phone-number 或其他接口获取>";
private static final String CARD_TEMPLATE_ID = "97ded6af-b5b5-45e1-ab8c-f07ea135a867.schema";
private static final String ROBOT_CODE = "<即应用的 clientId，可在应用详情页获取 https://open-dev.dingtalk.com/fe/app>";
private static final String LAST_MESSAGE = "<用于消息列表展示、搜索结果展示的文案>";
private static final String SEARCH_ICON = "<搜索结果展示的图标>";
private static final String SEARCH_DESC = "<用于搜索的字段，最多 200 个字符>";
private static final ObjectMapper objectMapper = new ObjectMapper();

/**
* @description 使用 Token 初始化账号Client
* @return Client
* @throws Exception
  */
  public static com.aliyun.dingtalkcard_1_0.Client createClient() throws Exception {
  Config config = new Config();
  config.protocol = "https";
  config.regionId = "central";
  return new com.aliyun.dingtalkcard_1_0.Client(config);
  }

public static void main(String[] args_) throws Exception {
Client client = Sample.createClient();
CreateAndDeliverHeaders createAndDeliverHeaders = new CreateAndDeliverHeaders();
createAndDeliverHeaders.xAcsDingtalkAccessToken = ACCESS_TOKEN;

    CreateAndDeliverRequest.CreateAndDeliverRequestImRobotOpenDeliverModel imRobotOpenDeliverModel = new CreateAndDeliverRequest.CreateAndDeliverRequestImRobotOpenDeliverModel()
        .setSpaceType("IM_ROBOT")
        .setRobotCode(ROBOT_CODE);
    CreateAndDeliverRequest.CreateAndDeliverRequestImRobotOpenSpaceModelSearchSupport imRobotOpenSpaceModelSearchSupport = new CreateAndDeliverRequest.CreateAndDeliverRequestImRobotOpenSpaceModelSearchSupport()
        .setSearchIcon(SEARCH_ICON)
        .setSearchDesc(SEARCH_DESC);

    java.util.Map<String, String> imRobotOpenSpaceModelLastMessageI18n = TeaConverter.buildMap(
        new TeaPair("ZH_CN", LAST_MESSAGE));

    CreateAndDeliverRequest.CreateAndDeliverRequestImRobotOpenSpaceModel imRobotOpenSpaceModel = new CreateAndDeliverRequest.CreateAndDeliverRequestImRobotOpenSpaceModel()
        .setSupportForward(true)
        .setLastMessageI18n(imRobotOpenSpaceModelLastMessageI18n)
        .setSearchSupport(imRobotOpenSpaceModelSearchSupport);

    // 此处使用了 MockData 作为测试数据，请结合真实场景设置卡片公有数据
    String cardDataString = """
      {
        "content": "# 流式富文本内容"
      }
    """;
    java.util.Map<String, String> cardDataCardParamMap = convertJsonValuesToString(
      objectMapper.readValue(cardDataString, new TypeReference<Map<String, Object>>() {
      }));
    CreateAndDeliverRequest.CreateAndDeliverRequestCardData cardData = new CreateAndDeliverRequest.CreateAndDeliverRequestCardData()
        .setCardParamMap(cardDataCardParamMap);

    CreateAndDeliverRequest createAndDeliverRequest = new CreateAndDeliverRequest()
        .setUserId(USER_ID)
        .setCardTemplateId(CARD_TEMPLATE_ID)
        // 用于标识卡片的唯一 ID，业务需自行建立关联关系，用于后续的卡片更新
        .setOutTrackId("test-out-track-id-" + new Date().getTime())
        .setCallbackType("STREAM")
        .setCardData(cardData)
        .setImRobotOpenSpaceModel(imRobotOpenSpaceModel)
        .setImRobotOpenDeliverModel(imRobotOpenDeliverModel)
        .setOpenSpaceId(
          "dtv1.card//im_robot." + USER_ID)
        .setUserIdType(1);
    try {
      client.createAndDeliverWithOptions(createAndDeliverRequest, createAndDeliverHeaders,
          new com.aliyun.teautil.models.RuntimeOptions());
    } catch (TeaException err) {
      if (!com.aliyun.teautil.Common.empty(err.code) && !com.aliyun.teautil.Common.empty(err.message)) {
        // err 中含有 code 和 message 属性，可帮助开发定位问题
      }
      System.out.println(err.code);
      System.out.println(err.message);
    } catch (Exception _err) {
      TeaException err = new TeaException(_err.getMessage(), _err);
      System.out.println(err.code);
      System.out.println(err.message);
      if (!com.aliyun.teautil.Common.empty(err.code) && !com.aliyun.teautil.Common.empty(err.message)) {
        // err 中含有 code 和 message 属性，可帮助开发定位问题
      }
    }
}

/**
* @description 由于接口要求卡片数据的键值对均为 string 类型，需要对卡片数据进行预处理
  */
  public static Map<String, String> convertJsonValuesToString(Map<String, Object> obj) {
  Map<String, String> result = new HashMap<>();

    for (Map.Entry<String, Object> entry : obj.entrySet()) {
      String key = entry.getKey();
      Object value = entry.getValue();

      if (value instanceof String) {
        result.put(key, (String) value);
      } else {
        try {
          result.put(key, objectMapper.writeValueAsString(value));
        } catch (JsonProcessingException e) {
          result.put(key, "");
        }
      }
    }

    return result;
}
}
```